package com.qualithm.platform

import java.io.Closeable
import okhttp3.Call
import okhttp3.Response
import okio.BufferedSource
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
 * The stream is read once. It doesn't reconnect: when it ends, after `sse:close`, open a new one,
 * and after `sse:gap` re-read the state you show, since events sent while away aren't replayed.
 *
 * A failure while reading, other than [close], throws a [PlatformError].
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

    @Volatile private var closed = false

    /** This stream, so that `for (event in stream)` reads it. */
    public operator fun iterator(): Iterator<T> = this

    /**
     * Waits for the next event.
     *
     * @return `false` once the server ends the stream or it's closed.
     * @throws PlatformError when reading fails, or an event's data doesn't decode.
     */
    override fun hasNext(): Boolean {
        if (next == null && !closed) next = advance()
        return next != null
    }

    /** Reads and decodes the next frame, closing the stream when it ends or fails. */
    private fun advance(): T? {
        val event =
            try {
                reader.read()
            } catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
                // Closing makes a blocked read fail; that's the end of the stream, not an error.
                if (!closed) {
                    close()
                    throw PlatformError.fromCause(error)
                }
                null
            }
        if (event == null) {
            close()
            return null
        }
        return try {
            decode(event)
        } catch (@Suppress("TooGenericExceptionCaught") error: Exception) {
            close()
            // The parser's message can quote the body, so it stays on the cause.
            throw PlatformError.Transport("event ${event.name} doesn't decode", error)
        }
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
     * Cancels the request and releases the connection. A read blocked on another thread returns,
     * and the stream then has no more events. Closing twice does nothing.
     */
    override fun close() {
        if (closed) return
        closed = true
        call.cancel()
        response.close()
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
 * Reads Server-Sent Events frames from a body, per the WHATWG parsing rules: lines end in CRLF, LF
 * or CR; a blank line dispatches; `:` starts a comment; one space after a field's colon is dropped;
 * a frame with no `data:` line is dropped, as is a frame the body ends before dispatching.
 */
internal class ServerSentEventReader(private val source: BufferedSource) {
    /** The next frame, or `null` at the end of the body. */
    fun read(): ServerSentEvent? {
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

    /** One line without its ending, or `null` when the body ends before the line does. */
    private fun readLine(): String? {
        val end = source.indexOfElement(LINE_ENDINGS)
        if (end < 0) return null
        val line = source.readUtf8(end)
        if (source.readByte() == CR && source.request(1) && source.buffer[0] == LF) {
            source.skip(1)
        }
        return line
    }

    private companion object {
        val LINE_ENDINGS = "\r\n".encodeUtf8()
        const val CR = '\r'.code.toByte()
        const val LF = '\n'.code.toByte()
    }
}
