package com.qualithm.platform

import com.qualithm.platform.generated.models.AutomationRun
import com.qualithm.platform.generated.models.SharedAutomationRunChange
import java.io.Closeable
import java.io.IOException
import java.math.BigDecimal
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.time.OffsetDateTime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** An interceptor that records each request and answers with a fixed body, without a network. */
private class StreamStub(
    private val status: Int = 200,
    private val body: () -> ResponseBody,
    private val failure: IOException? = null,
) : Interceptor {
    val requests = mutableListOf<Request>()

    override fun intercept(chain: Interceptor.Chain): Response {
        requests += chain.request()
        failure?.let { throw it }
        return Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(status)
            .message("stub")
            .body(body())
            .build()
    }
}

private val EVENT_STREAM = "text/event-stream; charset=utf-8".toMediaType()

private fun sse(text: String) = { text.toResponseBody(EVENT_STREAM) }

/**
 * A one-connection HTTP server on a real socket that answers with a chunked event stream, sent a
 * piece at a time with [send].
 */
private class SseServer : Closeable {
    private val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
    private val connected = CompletableFuture<Socket>()
    val url = "http://127.0.0.1:${server.localPort}"

    init {
        thread(isDaemon = true) {
            val socket = server.accept()
            val input = socket.getInputStream().bufferedReader()
            while (input.readLine().orEmpty().isNotEmpty()) {
                // Skip the request's headers.
            }
            val head =
                "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\n" +
                    "Transfer-Encoding: chunked\r\n\r\n"
            socket.getOutputStream().apply {
                write(head.toByteArray())
                flush()
            }
            connected.complete(socket)
        }
    }

    /** Sends [text] as one chunk. */
    fun send(text: String) {
        val bytes = text.toByteArray()
        connected.get(5, TimeUnit.SECONDS).getOutputStream().apply {
            write("${Integer.toHexString(bytes.size)}\r\n".toByteArray())
            write(bytes)
            write("\r\n".toByteArray())
            flush()
        }
    }

    /** Ends the chunked body cleanly and closes the connection. */
    fun finish() {
        connected.get(5, TimeUnit.SECONDS).apply {
            getOutputStream().apply {
                write("0\r\n\r\n".toByteArray())
                flush()
            }
            close()
        }
    }

    override fun close() {
        server.close()
        if (connected.isDone) connected.get().close()
    }
}

/** A body whose every read fails, as when the connection drops. */
private val failingBody = {
    object : okio.Source by Buffer() {
            override fun read(sink: Buffer, byteCount: Long): Long =
                throw IOException("Connection Reset")
        }
        .buffer()
        .asResponseBody(EVENT_STREAM, -1)
}

private fun json(status: Int, text: String) =
    StreamStub(status, { text.toResponseBody("application/json".toMediaType()) })

class EventStreamTest {
    private val teamId = "tm_01JAYQ4T7Z9K3M5N8P2R6S0V1W"
    private val deviceId = "dev_01JAYQ4T7Z9K3M5N8P2R6S0V1W"
    private val sentAt = "2026-10-26T09:30:00Z"
    private val time = OffsetDateTime.parse(sentAt)

    private fun client(stub: StreamStub) =
        PlatformClient(
            token = "qm_tok_test",
            environment = emptyMap(),
            httpClient = OkHttpClient.Builder().addInterceptor(stub).build(),
        )

    private val gap = "event: sse:gap\ndata: {\"sentAt\":\"$sentAt\"}\n\n"
    private val close = "event: sse:close\ndata: {\"sentAt\":\"$sentAt\"}\n\n"

    private val online =
        """{"deviceId":"$deviceId","online":true,"scopeId":"scp_1","lastSeenAt":"$sentAt",""" +
            """"metrics":{"temp":21.5}}"""

    private val teamBody =
        listOf(
                ": connected\r\n",
                "id: 1\r\nevent: sse:open\r\ndata: {\"ok\":true,\"sentAt\":\"$sentAt\"}\r\n\r\n",
                "id: 2\nevent: sse:gap\ndata: {\"sentAt\":\"$sentAt\"}\n\n",
                "event: sse:heartbeat\ndata: {\"sentAt\":\"$sentAt\"}\n\n",
                "event: sse:keepalive\rdata: {\"sentAt\":\"$sentAt\"}\r\r",
                "event:device.state\ndata:$online\n\n",
                "event: device.state\ndata: {\"deviceId\":\"$deviceId\",\n",
                "data: \"online\":false}\n\n",
                "event: automation.run\ndata: {\"id\":\"run_1\",\"automationId\":\"aut_1\",",
                "\"triggerType\":\"manual\",\"steps\":[],\"lastError\":null,",
                "\"status\":\"succeeded\",\"triggeredAt\":\"$sentAt\",\"executedAt\":null}\n\n",
                "event: sse:rotate\ndata: {\"sentAt\":\"$sentAt\",\"closeInMs\":30000}\n\n",
                "event: device.renamed\ndata: one\ndata: two\nid: 9\n\n",
                "event: sse:error\ndata: {\"status\":401,\"message\":\"token revoked\",",
                "\"code\":\"unauthorized\"}\n\n",
                "event: sse:close\ndata: {\"sentAt\":\"$sentAt\"}\n\n",
            )
            .joinToString("")

    @Test
    fun `reads every team event as its typed variant`() {
        val stub = StreamStub(body = sse(teamBody))

        val events = client(stub).streamEvents(teamId).use { it.asSequence().toList() }

        val request = stub.requests.single()
        assertEquals("https://api.qualithm.com/v1/teams/$teamId/events", request.url.toString())
        assertEquals("text/event-stream", request.header("Accept"))
        assertEquals("no-cache", request.header("Cache-Control"))
        assertEquals("Bearer qm_tok_test", request.header("Authorization"))
        assertEquals(11, events.size)

        val open = events[0] as TeamEvent.Open
        assertTrue(open.data.ok)
        assertEquals(time, open.data.sentAt)
        assertEquals("1", open.id)
        assertEquals("2", (events[1] as TeamEvent.Gap).id)
        assertEquals(time, (events[1] as TeamEvent.Gap).data.sentAt)
        assertNull((events[2] as TeamEvent.Heartbeat).id)
        assertEquals(time, (events[3] as TeamEvent.Keepalive).data.sentAt)

        val up = (events[4] as TeamEvent.DeviceState).data
        assertEquals(deviceId, up.deviceId)
        assertTrue(up.online)
        assertEquals("scp_1", up.scopeId)
        assertEquals(time, up.lastSeenAt)
        assertEquals(BigDecimal("21.5"), up.metrics?.get("temp"))

        val down = (events[5] as TeamEvent.DeviceState).data
        assertEquals(deviceId, down.deviceId)
        assertFalse(down.online)
        assertNull(down.scopeId)
        assertNull(down.lastSeenAt)
        assertNull(down.metrics)

        val run = (events[6] as TeamEvent.AutomationRun).data
        assertEquals("run_1", run.id)
        assertEquals(AutomationRun.Status.SUCCEEDED, run.status)
        assertEquals(AutomationRun.TriggerType.MANUAL, run.triggerType)
        assertNull(run.executedAt)
        assertEquals(30_000L, (events[7] as TeamEvent.Rotate).data.closeInMs)
        assertEquals(TeamEvent.Unknown("device.renamed", "one\ntwo", "9"), events[8])

        val error = events[9] as TeamEvent.Error
        assertEquals(PlatformErrorCode.UNAUTHORIZED, error.code)
        assertEquals(401L, error.data.status)
        assertEquals("token revoked", error.data.message)
        assertEquals(time, (events[10] as TeamEvent.Close).data.sentAt)
    }

    @Test
    fun `reads every shared dashboard event as its typed variant`() {
        val body =
            listOf(
                    ": hi\r\n",
                    "id: 1\r\nevent: sse:open\r\ndata: {\"ok\":true,\"sentAt\":\"$sentAt\"}\r\n\r\n",
                    "event: sse:gap\ndata: {\"sentAt\":\"$sentAt\"}\n\n",
                    "event: sse:heartbeat\ndata: {\"sentAt\":\"$sentAt\"}\n\n",
                    "event: sse:keepalive\ndata: {\"sentAt\":\"$sentAt\"}\n\n",
                    "id: 5\nevent: device.state\ndata: {\"deviceId\":\"$deviceId\",\"online\":true,",
                    "\"lastSeenAt\":\"$sentAt\",\"metrics\":{\"temp\":20}}\n\n",
                    "event: device.state\ndata: {\"deviceId\":\"$deviceId\",\n",
                    "data: \"online\":false}\n\n",
                    "event: automation.run\ndata: {\"automationId\":\"aut_1\",\"status\":\"failed\",",
                    "\"triggeredAt\":\"$sentAt\",\"executedAt\":\"$sentAt\"}\n\n",
                    "event: sse:rotate\ndata: {\"sentAt\":\"$sentAt\",\"closeInMs\":1}\n\n",
                    "event: sse:error\ndata: {\"status\":404,\"message\":\"gone\",\"code\":\"x\"}\n\n",
                    "event: sse:close\ndata: {\"sentAt\":\"$sentAt\"}\n\n",
                )
                .joinToString("")
        val stub = StreamStub(body = sse(body))

        val events =
            client(stub).streamSharedDashboardEvents("shr_secret").use { it.asSequence().toList() }

        val request = stub.requests.single()
        assertEquals("https://api.qualithm.com/v1/shared/dashboard/events", request.url.toString())
        assertEquals("text/event-stream", request.header("Accept"))
        assertEquals("Share shr_secret", request.header("Authorization"))
        assertEquals(10, events.size)

        assertEquals("1", (events[0] as SharedDashboardEvent.Open).id)
        assertEquals(time, (events[1] as SharedDashboardEvent.Gap).data.sentAt)
        assertEquals(time, (events[2] as SharedDashboardEvent.Heartbeat).data.sentAt)
        assertEquals(time, (events[3] as SharedDashboardEvent.Keepalive).data.sentAt)

        val up = events[4] as SharedDashboardEvent.DeviceState
        assertEquals("5", up.id)
        assertTrue(up.data.online)
        assertEquals(time, up.data.lastSeenAt)
        assertEquals(BigDecimal("20"), up.data.metrics?.get("temp"))

        val down = (events[5] as SharedDashboardEvent.DeviceState).data
        assertEquals(deviceId, down.deviceId)
        assertFalse(down.online)
        assertNull(down.lastSeenAt)
        assertNull(down.metrics)

        val run = (events[6] as SharedDashboardEvent.AutomationRun).data
        assertEquals(SharedAutomationRunChange.Status.FAILED, run.status)
        assertEquals(time, run.executedAt)
        // The shared stream never rotates, so this version reads it as unknown.
        val rotate = events[7] as SharedDashboardEvent.Unknown
        assertEquals("sse:rotate", rotate.name)
        assertEquals("""{"sentAt":"$sentAt","closeInMs":1}""", rotate.data)

        val error = events[8] as SharedDashboardEvent.Error
        assertEquals(PlatformErrorCode.UNKNOWN, error.code)
        assertEquals("gone", error.data.message)
        assertEquals(time, (events[9] as SharedDashboardEvent.Close).data.sentAt)
    }

    @Test
    fun `follows the frame parsing rules`() {
        val body =
            listOf(
                    "data\n\n", // a field with no colon has an empty value
                    "event: ignored\n\n", // no data, so nothing dispatches
                    "data:  two spaces\nretry: 10\nunknown: x\n\n",
                    "id: a\u0000b\ndata: x\n\n",
                    "event: cut\ndata: never dispatched",
                )
                .joinToString("")
        val stream = client(StreamStub(body = sse(body))).streamEvents(teamId)

        assertEquals(TeamEvent.Unknown("message", "", null), stream.next())
        assertEquals(TeamEvent.Unknown("message", " two spaces", null), stream.next())
        assertEquals(TeamEvent.Unknown("message", "x", null), stream.next())
        // The cut frame is dropped, and the body ended without sse:close.
        assertThrows(PlatformError.Transport::class.java) { stream.hasNext() }
    }

    @Test
    fun `iterates with a for loop and ends with no such element`() {
        val stream = client(StreamStub(body = sse(gap + close))).streamEvents(teamId)
        val names = mutableListOf<TeamEvent>()
        for (event in stream) names += event

        assertEquals(2, names.size)
        assertFalse(stream.hasNext())
        assertThrows(NoSuchElementException::class.java) { stream.next() }
    }

    private fun openFailure(stub: StreamStub): PlatformError =
        assertThrows(PlatformError::class.java) { client(stub).streamEvents(teamId) }

    @Test
    fun `turns a 401 into the matching error`() {
        val error = openFailure(json(401, """{"message":"invalid token","code":"unauthorized"}"""))

        assertTrue(error is PlatformError.Api)
        assertEquals(401, error.status)
        assertEquals(PlatformErrorCode.UNAUTHORIZED, error.code)
        assertEquals("invalid token", error.message)
    }

    @Test
    fun `turns a 404 into the matching error`() {
        val stub = json(404, """{"message":"share link not found","code":"not_found"}""")
        val error =
            assertThrows(PlatformError::class.java) {
                client(stub).streamSharedDashboardEvents("shr_secret")
            }

        assertEquals(404, error.status)
        assertEquals(PlatformErrorCode.NOT_FOUND, error.code)
        assertEquals("share link not found", error.message)
    }

    @Test
    fun `wraps a stream that never opened`() {
        val error =
            openFailure(StreamStub(body = sse(""), failure = IOException("Connection Refused")))

        assertTrue(error is PlatformError.Transport)
        assertEquals("request failed: connection refused", error.message)
    }

    @Test
    fun `names the status when an error body can't be read`() {
        val error = openFailure(StreamStub(500, failingBody))

        assertEquals(500, error.status)
        assertEquals(PlatformErrorCode.UNKNOWN, error.code)
        assertEquals("request failed with status 500", error.message)
    }

    @Test
    fun `fails on an event whose data doesn't decode`() {
        val body = "event: sse:open\ndata: {\"ok\":true}\n\nevent: sse:gap\ndata: null\n\n"
        val stream = client(StreamStub(body = sse(body))).streamEvents(teamId)

        val error = assertThrows(PlatformError.Transport::class.java) { stream.hasNext() }
        assertEquals("event sse:open doesn't decode", error.message)
        assertFalse(stream.hasNext())

        val nullData = client(StreamStub(body = sse(body.substringAfter("\n\n"))))
        assertThrows(PlatformError.Transport::class.java) {
            nullData.streamEvents(teamId).hasNext()
        }
    }

    @Test
    fun `stops reading once closed`() {
        val body = "event: sse:gap\ndata: {\"sentAt\":\"$sentAt\"}\n\n".repeat(3)
        val stream = client(StreamStub(body = sse(body))).streamEvents(teamId)

        assertTrue(stream.next() is TeamEvent.Gap)
        stream.close()
        stream.close()

        assertFalse(stream.hasNext())
    }

    /** Waits until [reader] is blocked reading its socket. */
    private fun awaitSocketRead(reader: Thread) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        fun inSocketRead() =
            reader.stackTrace.any {
                it.className.startsWith("sun.nio.ch.NioSocketImpl") &&
                    it.methodName.contains("read")
            }
        while (!inSocketRead()) {
            check(reader.isAlive) { "reader ended before blocking on the socket" }
            check(System.nanoTime() < deadline) { "reader never blocked on the socket" }
            Thread.sleep(1)
        }
    }

    @Test
    fun `close ends a read blocked on another thread`() {
        SseServer().use { server ->
            val stream =
                PlatformClient(
                        token = "qm_tok_test",
                        baseUrl = server.url,
                        environment = emptyMap(),
                    )
                    .streamEvents(teamId)
            server.send(gap)
            assertTrue(stream.next() is TeamEvent.Gap)

            val more = AtomicReference<Boolean>()
            val reader = thread { more.set(stream.hasNext()) }
            awaitSocketRead(reader)
            stream.close()
            reader.join(TimeUnit.SECONDS.toMillis(5))

            assertFalse(reader.isAlive)
            assertEquals(false, more.get())
        }
    }

    @Test
    fun `dispatches an event that ends in a bare CR without waiting for the next frame`() {
        SseServer().use { server ->
            val stream =
                PlatformClient(
                        token = "qm_tok_test",
                        baseUrl = server.url,
                        environment = emptyMap(),
                    )
                    .streamEvents(teamId)
            val executor = Executors.newSingleThreadExecutor()
            try {
                server.send("event: sse:gap\rdata: {\"sentAt\":\"$sentAt\"}\r\r")
                val first = executor.submit<TeamEvent> { stream.next() }
                assertTrue(first.get(5, TimeUnit.SECONDS) is TeamEvent.Gap)

                server.send("\nevent: sse:heartbeat\r\ndata: {\"sentAt\":\"$sentAt\"}\r\n\r\n")
                val second = executor.submit<TeamEvent> { stream.next() }
                assertTrue(second.get(5, TimeUnit.SECONDS) is TeamEvent.Heartbeat)
            } finally {
                stream.close()
                executor.shutdownNow()
            }
        }
    }

    @Test
    fun `fails when the response isn't an event stream`() {
        val json =
            openFailure(
                StreamStub(body = { "{}".toResponseBody("application/json".toMediaType()) })
            )
        assertTrue(json is PlatformError.Transport)
        assertEquals("event stream answered with application/json", json.message)

        val none = openFailure(StreamStub(body = { "{}".toResponseBody(null) }))
        assertEquals("event stream answered with no content type", none.message)
    }

    @Test
    fun `ends after sse close`() {
        val body = "event: sse:close\ndata: {\"sentAt\":\"$sentAt\"}\n\n$gap"
        val stream = client(StreamStub(body = sse(body))).streamEvents(teamId)

        assertTrue(stream.next() is TeamEvent.Close)
        assertFalse(stream.hasNext())
    }

    @Test
    fun `fails when the body ends before sse close`() {
        SseServer().use { server ->
            val stream =
                PlatformClient(
                        token = "qm_tok_test",
                        baseUrl = server.url,
                        environment = emptyMap(),
                    )
                    .streamEvents(teamId)
            server.send(gap)
            server.send(gap)
            server.finish()

            assertTrue(stream.next() is TeamEvent.Gap)
            assertTrue(stream.next() is TeamEvent.Gap)
            val error = assertThrows(PlatformError.Transport::class.java) { stream.hasNext() }
            assertEquals("event stream ended before sse:close", error.message)
            assertFalse(stream.hasNext())
        }
    }

    @Test
    fun `decodes an unknown enum value to the fallback`() {
        val run =
            "event: automation.run\ndata: {\"id\":\"run_1\",\"automationId\":\"aut_1\"," +
                "\"triggerType\":\"geofence\",\"steps\":[],\"lastError\":null," +
                "\"status\":\"paused\",\"triggeredAt\":\"$sentAt\",\"executedAt\":null}\n\n"
        val shared =
            "event: automation.run\ndata: {\"automationId\":\"aut_1\",\"status\":\"paused\"," +
                "\"triggeredAt\":\"$sentAt\",\"executedAt\":null}\n\n"

        val team = client(StreamStub(body = sse(run + close))).streamEvents(teamId).next()
        val dashboard =
            client(StreamStub(body = sse(shared + close))).streamSharedDashboardEvents("s").next()

        val data = (team as TeamEvent.AutomationRun).data
        assertEquals(AutomationRun.Status.UNKNOWN_DEFAULT_OPEN_API, data.status)
        assertEquals(AutomationRun.TriggerType.UNKNOWN_DEFAULT_OPEN_API, data.triggerType)
        assertEquals(
            SharedAutomationRunChange.Status.UNKNOWN_DEFAULT_OPEN_API,
            (dashboard as SharedDashboardEvent.AutomationRun).data.status,
        )
    }

    @Test
    fun `skips a leading byte order mark`() {
        val events = client(StreamStub(body = sse("\uFEFF$gap$close"))).streamEvents(teamId)

        assertTrue(events.next() is TeamEvent.Gap)
    }

    @Test
    fun `fails on a line over the limit`() {
        val long = "data: " + "x".repeat(1 shl 20) + "\n\n"
        val stream = client(StreamStub(body = sse(long))).streamEvents(teamId)

        val error = assertThrows(PlatformError.Transport::class.java) { stream.hasNext() }
        assertEquals("event stream line exceeds 1048576 bytes", error.message)
        assertFalse(stream.hasNext())
        assertThrows(PlatformError.Transport::class.java) {
            ServerSentEventReader(Buffer().writeUtf8("data: 1234\n\n"), 8).read()
        }
    }

    @Test
    fun `wraps a malformed base URL and a failing interceptor`() {
        val url =
            assertThrows(PlatformError.Transport::class.java) {
                PlatformClient(token = "t", baseUrl = "not a url", environment = emptyMap())
                    .streamEvents(teamId)
            }
        assertTrue(url.cause is IllegalArgumentException)

        val broken = Interceptor { throw IllegalStateException("Interceptor Broke") }
        val error =
            assertThrows(PlatformError.Transport::class.java) {
                PlatformClient(
                        token = "t",
                        environment = emptyMap(),
                        httpClient = OkHttpClient.Builder().addInterceptor(broken).build(),
                    )
                    .streamEvents(teamId)
            }
        assertEquals("request failed: interceptor broke", error.message)
    }

    @Test
    fun `fails when the connection drops mid-stream`() {
        val stream = client(StreamStub(body = failingBody)).streamEvents(teamId)

        val error = assertThrows(PlatformError.Transport::class.java) { stream.hasNext() }
        assertEquals("request failed: connection reset", error.message)
        assertFalse(stream.hasNext())
    }
}
