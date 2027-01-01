package com.tamimarafat.ferngeist.acp.bridge.connection.transport

import com.agentclientprotocol.rpc.JsonRpcNotification
import com.agentclientprotocol.rpc.MethodName
import com.agentclientprotocol.rpc.TransportFrame
import com.agentclientprotocol.transport.Transport
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The gateway's notice to discard every update a tail load has sent; also its `sessionUpdate` kind here. */
internal const val LOAD_RESET_METHOD = "_ferngeist/load_reset"

/** The gateway's notice that it replays a session itself; also its `sessionUpdate` kind here. */
internal const val RESUMED_METHOD = "_ferngeist/resumed"

/**
 * Hands the gateway's notices about a replay on as `session/update`s carrying the number of updates
 * still to come. They mean something only in their place among the updates, and only updates stay
 * in order with each other: the SDK queues them per session and runs the handlers of other
 * notifications at once.
 */
internal class InBandReplayNotices(
    private val delegate: Transport,
) : Transport by delegate {
    override fun onFrame(handler: (TransportFrame) -> Unit) {
        delegate.onFrame { frame ->
            val notice = (frame as? TransportFrame.Single)?.message as? JsonRpcNotification
            when (notice?.method?.name) {
                LOAD_RESET_METHOD -> {
                    handler(notice.asUpdate(countKey = "updates") ?: frame)
                }

                // The notice itself still goes out, for its own handler.
                RESUMED_METHOD -> {
                    handler(frame)
                    notice.asUpdate(countKey = "replayedFrames")?.let(handler)
                }

                else -> {
                    handler(frame)
                }
            }
        }
    }
}

private fun JsonRpcNotification.asUpdate(countKey: String): TransportFrame? {
    val fields = params as? JsonObject ?: return null
    val sessionId = fields["sessionId"] ?: return null
    val update =
        buildJsonObject {
            put("sessionId", sessionId)
            putJsonObject("update") {
                put("sessionUpdate", method.name)
                fields[countKey]?.let { put("updates", it) }
            }
        }
    return TransportFrame.Single(JsonRpcNotification(method = MethodName("session/update"), params = update))
}
