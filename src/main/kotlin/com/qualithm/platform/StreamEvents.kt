package com.qualithm.platform

import com.qualithm.platform.generated.infrastructure.Serializer
import com.qualithm.platform.generated.models.AutomationRun as AutomationRunModel
import com.qualithm.platform.generated.models.DeviceStateChange
import com.qualithm.platform.generated.models.SharedAutomationRunChange
import com.qualithm.platform.generated.models.SharedDeviceStateChange
import com.qualithm.platform.generated.models.StreamClose
import com.qualithm.platform.generated.models.StreamError
import com.qualithm.platform.generated.models.StreamGap
import com.qualithm.platform.generated.models.StreamHeartbeat
import com.qualithm.platform.generated.models.StreamKeepalive
import com.qualithm.platform.generated.models.StreamOpen
import com.qualithm.platform.generated.models.StreamRotate

/**
 * One event from a team's stream, read with [PlatformClient.streamEvents]. Each variant is one SSE
 * `event:` name and wraps its `data:` as the generated model.
 */
public sealed interface TeamEvent {
    /** The frame's `id:` field, numbering this connection's events, or `null` when it has none. */
    public val id: String?

    /**
     * `sse:open`: the stream is open.
     *
     * @property data The event's payload.
     */
    public data class Open(val data: StreamOpen, override val id: String? = null) : TeamEvent

    /**
     * `sse:gap`: events may have been missed; re-read the state you show. The server sends it only
     * to a request carrying `Last-Event-ID`, which this reader never sends.
     *
     * @property data The event's payload.
     */
    public data class Gap(val data: StreamGap, override val id: String? = null) : TeamEvent

    /**
     * `sse:heartbeat`: the stream is alive; ignore it.
     *
     * @property data The event's payload.
     */
    public data class Heartbeat(val data: StreamHeartbeat, override val id: String? = null) :
        TeamEvent

    /**
     * `sse:keepalive`: keeps an idle connection open; ignore it.
     *
     * @property data The event's payload.
     */
    public data class Keepalive(val data: StreamKeepalive, override val id: String? = null) :
        TeamEvent

    /**
     * `sse:rotate`: the server ends the stream after `closeInMs`; open a new one.
     *
     * @property data The event's payload.
     */
    public data class Rotate(val data: StreamRotate, override val id: String? = null) : TeamEvent

    /**
     * `sse:error`: the stream's credential or access no longer holds; `sse:close` follows.
     *
     * @property data The event's payload.
     */
    public data class Error(val data: StreamError, override val id: String? = null) : TeamEvent {
        /** The payload's stable code. Branch on it, never on the message. */
        val code: PlatformErrorCode
            get() = PlatformErrorCode.fromValue(data.code)
    }

    /**
     * `sse:close`: the stream's last event. Reconnect, unless an `sse:error` came first.
     *
     * @property data The event's payload.
     */
    public data class Close(val data: StreamClose, override val id: String? = null) : TeamEvent

    /**
     * `device.state`: a device came online, reported, or went offline. Offline, it carries only
     * `deviceId` and `online`.
     *
     * @property data The event's payload.
     */
    public data class DeviceState(val data: DeviceStateChange, override val id: String? = null) :
        TeamEvent

    /**
     * `automation.run`: an automation run started or changed status.
     *
     * @property data The event's payload.
     */
    public data class AutomationRun(val data: AutomationRunModel, override val id: String? = null) :
        TeamEvent

    /**
     * An event this version doesn't know yet.
     *
     * @property name The SSE `event:` name.
     * @property data The raw `data:` field.
     */
    public data class Unknown(val name: String, val data: String, override val id: String? = null) :
        TeamEvent
}

/**
 * One event from a shared dashboard's stream, read with
 * [PlatformClient.streamSharedDashboardEvents]. Each variant is one SSE `event:` name and wraps its
 * `data:` as the generated model.
 */
public sealed interface SharedDashboardEvent {
    /** The frame's `id:` field, numbering this connection's events, or `null` when it has none. */
    public val id: String?

    /**
     * `sse:open`: the stream is open.
     *
     * @property data The event's payload.
     */
    public data class Open(val data: StreamOpen, override val id: String? = null) :
        SharedDashboardEvent

    /**
     * `sse:gap`: events may have been missed; re-read the dashboard. The server sends it only to a
     * request carrying `Last-Event-ID`, which this reader never sends.
     *
     * @property data The event's payload.
     */
    public data class Gap(val data: StreamGap, override val id: String? = null) :
        SharedDashboardEvent

    /**
     * `sse:heartbeat`: the stream is alive; ignore it.
     *
     * @property data The event's payload.
     */
    public data class Heartbeat(val data: StreamHeartbeat, override val id: String? = null) :
        SharedDashboardEvent

    /**
     * `sse:keepalive`: keeps an idle connection open; ignore it.
     *
     * @property data The event's payload.
     */
    public data class Keepalive(val data: StreamKeepalive, override val id: String? = null) :
        SharedDashboardEvent

    /**
     * `sse:error`: the share link no longer resolves; `sse:close` follows.
     *
     * @property data The event's payload.
     */
    public data class Error(val data: StreamError, override val id: String? = null) :
        SharedDashboardEvent {
        /** The payload's stable code. Branch on it, never on the message. */
        val code: PlatformErrorCode
            get() = PlatformErrorCode.fromValue(data.code)
    }

    /**
     * `sse:close`: the stream's last event. Reconnect, unless an `sse:error` came first.
     *
     * @property data The event's payload.
     */
    public data class Close(val data: StreamClose, override val id: String? = null) :
        SharedDashboardEvent

    /**
     * `device.state`: one of the dashboard's devices came online, reported, or went offline.
     * Offline, it carries only `deviceId` and `online`.
     *
     * @property data The event's payload.
     */
    public data class DeviceState(
        val data: SharedDeviceStateChange,
        override val id: String? = null,
    ) : SharedDashboardEvent

    /**
     * `automation.run`: one of the dashboard's automations ran or changed status.
     *
     * @property data The event's payload.
     */
    public data class AutomationRun(
        val data: SharedAutomationRunChange,
        override val id: String? = null,
    ) : SharedDashboardEvent

    /**
     * An event this version doesn't know yet.
     *
     * @property name The SSE `event:` name.
     * @property data The raw `data:` field.
     */
    public data class Unknown(val name: String, val data: String, override val id: String? = null) :
        SharedDashboardEvent
}

/** Decodes a frame's `data:` as [T] with the generated client's Moshi; throws when it doesn't. */
private inline fun <reified T> ServerSentEvent.payload(): T =
    Serializer.moshi.adapter(T::class.java).fromJson(data)
        ?: throw IllegalStateException("null data")

/** Types one frame of a team's stream. */
internal fun teamEvent(frame: ServerSentEvent): TeamEvent =
    with(frame) {
        when (name) {
            "sse:open" -> TeamEvent.Open(payload(), id)
            "sse:gap" -> TeamEvent.Gap(payload(), id)
            "sse:heartbeat" -> TeamEvent.Heartbeat(payload(), id)
            "sse:keepalive" -> TeamEvent.Keepalive(payload(), id)
            "sse:rotate" -> TeamEvent.Rotate(payload(), id)
            "sse:error" -> TeamEvent.Error(payload(), id)
            "sse:close" -> TeamEvent.Close(payload(), id)
            "device.state" -> TeamEvent.DeviceState(payload(), id)
            "automation.run" -> TeamEvent.AutomationRun(payload(), id)
            else -> TeamEvent.Unknown(name, data, id)
        }
    }

/** Types one frame of a shared dashboard's stream. */
internal fun sharedDashboardEvent(frame: ServerSentEvent): SharedDashboardEvent =
    with(frame) {
        when (name) {
            "sse:open" -> SharedDashboardEvent.Open(payload(), id)
            "sse:gap" -> SharedDashboardEvent.Gap(payload(), id)
            "sse:heartbeat" -> SharedDashboardEvent.Heartbeat(payload(), id)
            "sse:keepalive" -> SharedDashboardEvent.Keepalive(payload(), id)
            "sse:error" -> SharedDashboardEvent.Error(payload(), id)
            "sse:close" -> SharedDashboardEvent.Close(payload(), id)
            "device.state" -> SharedDashboardEvent.DeviceState(payload(), id)
            "automation.run" -> SharedDashboardEvent.AutomationRun(payload(), id)
            else -> SharedDashboardEvent.Unknown(name, data, id)
        }
    }
