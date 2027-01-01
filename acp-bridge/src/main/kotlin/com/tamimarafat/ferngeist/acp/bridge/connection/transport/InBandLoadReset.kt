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

/**
 * Hands `_ferngeist/load_reset` on as a `session/update`. It cuts the updates before it, and only
 * updates stay in order with each other: the SDK queues them per session and runs the handlers of
 * other notifications at once.
 */
internal class InBandLoadReset(
    private val delegate: Transport,
) : Transport by delegate {
    override fun onFrame(handler: (TransportFrame) -> Unit) {
        delegate.onFrame { handler(it.resetAsUpdate()) }
    }
}

private fun TransportFrame.resetAsUpdate(): TransportFrame {
    val notification = (this as? TransportFrame.Single)?.message as? JsonRpcNotification
    if (notification?.method?.name != LOAD_RESET_METHOD) return this
    val sessionId = (notification.params as? JsonObject)?.get("sessionId") ?: return this
    val params =
        buildJsonObject {
            put("sessionId", sessionId)
            putJsonObject("update") { put("sessionUpdate", LOAD_RESET_METHOD) }
        }
    return TransportFrame.Single(JsonRpcNotification(method = MethodName("session/update"), params = params))
}
