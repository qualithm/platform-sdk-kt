package com.qualithm.platform

import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.Call
import okhttp3.Response
import okio.BufferedSource
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8

/**
 * A live event stream from the API, read one event at a time.
 *
 * Reading blocks the calling thread until the next event arrives, so on Android read off the main
 * thread. Iterate it, or turn it into a sequence with `asSequence()`, and close it when done:
 * ```kotlin
 * platform.streamEvents(teamId).use { events ->
 *     for (event in events) println(event)
 * }
 * ```
 *
 * The stream is read once, and it doesn't reconnect. It ends after yielding `sse:close`: open a new
 * one, unless an `sse:error` came first. A body that stops before `sse:close` is a dropped
 * connection, and throws [PlatformError.Transport]; reconnect then too. It never sends
 * `Last-Event-ID`, so a new stream starts fresh rather than resuming, and missed events aren't
 * replayed: re-read the state you show.
 *
 * A failure while reading, other than [close], throws a [PlatformError]. A stream that goes silent
 * for longer than its read timeout fails with [PlatformError.Transport]; treat that as a cue to
 * reconnect.
 *
 * @param T The stream's event type.
 */
public class EventStream<out T>
internal constructor(
    private val call: Call,
    private val response: Response,
    private val decode: (ServerSentEvent) -> T,
) : Iterator<T>, Closeable {
    private val reader = ServerSentEventReader(response.body.source())
    private var next: T? = null
    private val closed = AtomicBoolean(false)
    private val reading = AtomicBoolean(false)
    private val released = AtomicBoolean(false)

    /** This stream, so that `for (event in stream)` reads it. */
    public operator fun iterator(): Iterator<T> = this

    /**
     * Waits for the next event.
     *
     * @return `false` once the stream has yielded `sse:close` or been closed.
     * @throws PlatformError when reading fails, or an event's data doesn't decode.
     */
    override fun hasNext(): Boolean {
        if (next == null && !closed.get()) next = advance()
        return next != null
    }

    /** Reads the next event; the reading thread releases the response once the stream ends. */
    private fun advance(): T? {
        reading.set(true)
        return try {
            if (closed.get()) null else readEvent()
        } finally {
            reading.set(false)
            if (closed.get()) {
                call.cancel()
                release()
            }
        }
    }

    /** Reads and decodes one frame, marking the stream ended when it ends or fails. */
    private fun readEvent(): T? {
        val event = readFrame()
        if (event == null && !closed.getAndSet(true)) {
            // Only sse:close ends a stream; a body that just stops is a dropped connection.
            throw PlatformError.Transport("event stream ended before sse:close")
        }
        return event?.let(::decodeEvent)
    }

    /** The next frame, or `null` at the end of the body or when [close] interrupted the read. */
    private fun readFrame(): ServerSentEvent? =
        try {
            reader.read()
        } catch (error: PlatformError) {
            closed.set(true)
            throw error
        } catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
            // Closing makes a blocked read fail; that's the end of the stream, not an error.
            if (closed.getAndSet(true)) null else throw PlatformError.fromCause(error)
        }

    private fun decodeEvent(event: ServerSentEvent): T {
        val decoded =
            try {
                decode(event)
            } catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
                closed.set(true)
                // The parser's message can quote the body, so it stays on the cause.
                throw PlatformError.Transport("event ${event.name} doesn't decode", error)
            }
        if (event.name == CLOSE) closed.set(true)
        return decoded
    }

    /**
     * Waits for and returns the next event.
     *
     * @throws NoSuchElementException when the stream has ended.
     * @throws PlatformError when reading fails, or an event's data doesn't decode.
     */
    override fun next(): T {
        if (!hasNext()) throw NoSuchElementException("event stream ended")
        @Suppress("UNCHECKED_CAST") val event = next as T
        next = null
        return event
    }

    /**
     * Ends the stream. Safe from any thread: it cancels the request, so a read blocked on another
     * thread returns `false`, and that thread releases the connection. Closing twice does nothing.
     */
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        call.cancel()
        if (!reading.get()) release()
    }

    /** Closes the response once, whichever of [close] and the reading thread gets there first. */
    private fun release() {
        if (released.compareAndSet(false, true)) response.close()
    }

    private companion object {
        const val CLOSE = "sse:close"
    }
}

/**
 * One Server-Sent Events frame, as sent.
 *
 * @property name The `event:` field, or `message` when the frame has none.
 * @property data The `data:` lines, joined with `\n`.
 * @property id The frame's own `id:` field, if it has one.
 */
internal data class ServerSentEvent(val name: String, val data: String, val id: String?)

/**
 * Reads Server-Sent Events frames from a body, per the WHATWG parsing rules: a leading BOM is
 * dropped; lines end in CRLF, LF or CR; a blank line dispatches; `:` starts a comment; one space
 * after a field's colon is dropped; a frame with no `data:` line is dropped, as is a frame the body
 * ends before dispatching. A line longer than [maxLineBytes] fails the stream.
 */
internal class ServerSentEventReader(
    private val source: BufferedSource,
    private val maxLineBytes: Long = MAX_LINE_BYTES,
) {
    private var started = false
    private var afterCr = false

    /** The next frame, or `null` at the end of the body. */
    fun read(): ServerSentEvent? {
        if (!started) {
            started = true
            if (source.rangeEquals(0, BOM)) source.skip(BOM.size.toLong())
        }
        val frame = Frame()
        var line = readLine()
        while (line != null && !(line.isEmpty() && frame.hasData)) {
            if (line.isEmpty()) frame.reset() else if (!line.startsWith(':')) frame.add(line)
            line = readLine()
        }
        return line?.let { frame.toEvent() }
    }

    /** The fields of the frame being read. */
    private class Frame {
        private var name = ""
        private var id: String? = null
        private val data = StringBuilder()
        var hasData = false
            private set

        /** Applies one `field: value` line; unknown fields, such as `retry`, are ignored. */
        fun add(line: String) {
            val colon = line.indexOf(':')
            val field = if (colon < 0) line else line.substring(0, colon)
            val value = if (colon < 0) "" else line.substring(colon + 1).removePrefix(" ")
            when (field) {
                "event" -> name = value
                "data" -> {
                    if (hasData) data.append('\n')
                    data.append(value)
                    hasData = true
                }
                "id" -> if ('\u0000' !in value) id = value
            }
        }

        /** Drops a frame that ended with no `data:` line. */
        fun reset() {
            name = ""
            id = null
        }

        fun toEvent() = ServerSentEvent(name.ifEmpty { "message" }, data.toString(), id)
    }

    /**
     * One line without its ending, or `null` when the body ends before the line does. A CR ending
     * is remembered rather than looked past, so an event never waits on the next frame's first
     * byte.
     */
    private fun readLine(): String? {
        if (afterCr && source.request(1) && source.buffer[0] == LF) source.skip(1)
        afterCr = false
        var end = -1L
        var scanned = 0L
        while (end < 0 && source.request(scanned + 1)) {
            end = source.buffer.indexOfElement(LINE_ENDINGS, scanned)
            scanned = source.buffer.size
            if ((if (end < 0) scanned else end) > maxLineBytes) {
                throw PlatformError.Transport("event stream line exceeds $maxLineBytes bytes")
            }
        }
        if (end < 0) return null
        val line = source.readUtf8(end)
        afterCr = source.readByte() == CR
        return line
    }

    private companion object {
        const val MAX_LINE_BYTES = 1L shl 20
        val BOM = "efbbbf".decodeHex()
        val LINE_ENDINGS = "\r\n".encodeUtf8()
        const val CR = '\r'.code.toByte()
        const val LF = '\n'.code.toByte()
    }
}
