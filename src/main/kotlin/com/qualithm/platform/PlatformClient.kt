package com.qualithm.platform

import com.qualithm.platform.generated.infrastructure.ClientError
import com.qualithm.platform.generated.infrastructure.ClientException
import com.qualithm.platform.generated.infrastructure.ServerError
import com.qualithm.platform.generated.infrastructure.ServerException
import java.io.IOException
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * The Qualithm Platform API, authenticated with one API token.
 *
 * Each generated `…Api` class is one resource group from the spec. [api] binds one to this client,
 * and [call] runs calls so that every failure is a [PlatformError]:
 * ```kotlin
 * val platform = PlatformClient()
 * val page = platform.call { api(::DevicesApi).listDevices() }
 * ```
 *
 * Generated calls block the calling thread, so on Android make them off the main thread.
 *
 * The event streams answer only Server-Sent Events, so read them with [streamEvents] and
 * [streamSharedDashboardEvents] rather than the generated `EventsApi.streamEvents` and
 * `DashboardsApi.streamSharedDashboardEvents`. A stream ignores [httpClient]'s call timeout, since
 * it stays open as long as the server keeps it, and fails with [PlatformError.Transport] after 45
 * seconds without a byte, whether waiting for the response headers or for the next event; the
 * server sends a heartbeat far more often, so treat that failure as a cue to reconnect.
 *
 * @param token An API token (`qm_tok_…`). Defaults to `QUALITHM_API_TOKEN`.
 * @param baseUrl The API's base URL. Defaults to `QUALITHM_API_URL`, else [DEFAULT_BASE_URL].
 * @param environment Where the defaults are read from.
 * @param httpClient The OkHttp client to send requests with; this client adds the token to a copy
 *   of it, sharing its connection pool. Defaults to a new one.
 * @throws PlatformError.MissingToken when no token is given or set.
 */
public class PlatformClient(
    token: String? = null,
    baseUrl: String? = null,
    environment: Map<String, String> = System.getenv(),
    httpClient: OkHttpClient? = null,
) {
    /** The API's base URL, without a trailing `/`. */
    public val baseUrl: String

    /**
     * The OkHttp client every generated API class sends with; it adds the token to each request.
     */
    public val httpClient: OkHttpClient

    private val apis = ConcurrentHashMap<Any, Any>()

    init {
        fun set(name: String) = environment[name]?.takeIf { it.isNotEmpty() }
        val bearer = (token ?: set("QUALITHM_API_TOKEN"))?.takeIf { it.isNotEmpty() }
        if (bearer == null) throw PlatformError.MissingToken()
        this.baseUrl = (baseUrl ?: set("QUALITHM_API_URL") ?: DEFAULT_BASE_URL).trimEnd('/')
        val authorize = Interceptor { chain ->
            val authorization =
                chain.request().tag(Authorization::class.java)?.value ?: "Bearer $bearer"
            chain.proceed(
                chain.request().newBuilder().header("Authorization", authorization).build()
            )
        }
        // First, so the caller's own interceptors see the request as sent.
        this.httpClient =
            (httpClient ?: OkHttpClient())
                .newBuilder()
                .apply { interceptors().add(0, authorize) }
                .build()
    }

    /**
     * One generated API class, bound to this client and created once per factory.
     *
     * @param factory A generated API class's constructor, such as `::DevicesApi`.
     * @return The instance for this client.
     */
    public fun <T : Any> api(factory: (basePath: String, client: Call.Factory) -> T): T {
        @Suppress("UNCHECKED_CAST")
        return apis.computeIfAbsent(factory) { factory(baseUrl, httpClient) } as T
    }

    /**
     * Runs generated calls and turns every failure into a [PlatformError].
     *
     * @param operation The calls to run, with this client as the receiver.
     * @return The operation's result.
     * @throws PlatformError for every failure.
     */
    public fun <T> call(operation: PlatformClient.() -> T): T =
        try {
            operation()
        } catch (error: PlatformError) {
            throw error
        } catch (error: ClientException) {
            throw PlatformError.fromResponse(
                error.statusCode,
                (error.response as? ClientError<*>)?.body as? String,
                error,
            )
        } catch (error: ServerException) {
            throw PlatformError.fromResponse(
                error.statusCode,
                (error.response as? ServerError<*>)?.body as? String,
                error,
            )
        } catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
            throw PlatformError.fromCause(error)
        }

    /**
     * Opens the team's live event stream: each `device.state` and `automation.run` as it happens,
     * with the `sse:*` events that run the stream.
     *
     * @param teamId The team the token belongs to.
     * @return The open stream; close it when done.
     * @throws PlatformError when the stream doesn't open.
     */
    public fun streamEvents(teamId: String): EventStream<TeamEvent> =
        openStream(listOf("v1", "teams", teamId, "events"), null, ::teamEvent)

    /**
     * Opens a shared dashboard's live event stream, authenticated with its share link's token
     * instead of this client's API token.
     *
     * @param shareToken The share link's token, sent as `Authorization: Share <token>`.
     * @return The open stream; close it when done.
     * @throws PlatformError when the stream doesn't open.
     */
    public fun streamSharedDashboardEvents(shareToken: String): EventStream<SharedDashboardEvent> =
        openStream(
            listOf("v1", "shared", "dashboard", "events"),
            Authorization("Share $shareToken"),
            ::sharedDashboardEvent,
        )

    /** Sends the stream request and returns its body as an [EventStream], or throws its error. */
    private fun <T> openStream(
        path: List<String>,
        authorization: Authorization?,
        decode: (ServerSentEvent) -> T,
    ): EventStream<T> {
        val call: Call
        val response =
            try {
                val url =
                    baseUrl
                        .toHttpUrl()
                        .newBuilder()
                        .apply { path.forEach(::addPathSegment) }
                        .build()
                val request =
                    Request.Builder()
                        .url(url)
                        .header("Accept", EVENT_STREAM)
                        .header("Cache-Control", "no-cache")
                        .tag(Authorization::class.java, authorization)
                        .build()
                call = streamClient.newCall(request)
                call.execute()
            } catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
                // A malformed base URL, a failed connection or a caller's interceptor.
                throw PlatformError.fromCause(error)
            }
        requireEventStream(response)
        return EventStream(call, response, decode)
    }

    /** Throws the error a stream response carries, or a mismatched content type. */
    private fun requireEventStream(response: Response) {
        if (!response.isSuccessful) {
            val body =
                try {
                    response.use { it.body.string() }
                } catch (_: IOException) {
                    null
                }
            throw PlatformError.fromResponse(response.code, body)
        }
        val type = response.body.contentType()?.let { "${it.type}/${it.subtype}" }
        if (type != EVENT_STREAM) {
            response.close()
            throw PlatformError.Transport("event stream answered with ${type ?: "no content type"}")
        }
    }

    /**
     * [httpClient] for streams: no call timeout, since a stream stays open for as long as the
     * server keeps it, and a read timeout well above the server's heartbeat interval, so a
     * connection that goes silent fails with [PlatformError.Transport] instead of hanging.
     */
    private val streamClient: OkHttpClient by lazy {
        this.httpClient
            .newBuilder()
            .callTimeout(Duration.ZERO)
            .readTimeout(STREAM_READ_TIMEOUT)
            .build()
    }

    /** An `Authorization` header that replaces the API token on one request. */
    private class Authorization(val value: String)

    /** Constants shared by every client. */
    public companion object {
        private const val EVENT_STREAM = "text/event-stream"

        /** Heartbeats arrive about every 10 seconds, so this much silence means a dead stream. */
        private val STREAM_READ_TIMEOUT = Duration.ofSeconds(45)

        /** The production API; `QUALITHM_API_URL` or `baseUrl` points the client elsewhere. */
        public const val DEFAULT_BASE_URL: String = "https://api.qualithm.com"
    }
}
