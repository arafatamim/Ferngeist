package com.tamimarafat.ferngeist.acp.bridge.connection.transport

import com.agentclientprotocol.rpc.JsonRpcRequest
import com.agentclientprotocol.rpc.JsonRpcResponse
import com.agentclientprotocol.rpc.MethodName
import com.agentclientprotocol.rpc.RequestId
import com.agentclientprotocol.rpc.TransportFrame
import com.agentclientprotocol.transport.Transport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

private const val PROBE_TIMEOUT_MS = 2_000L
private const val PROBE_PREFIX = "ferngeist-ping-"

/**
 * One per socket. The SDK allocates integer IDs. Using a distinct string ID lets us retire
 * a probe on streaming activity without sending $/cancel_request or waiting for its reply.
 */
internal class ForegroundProbeTransport(
    private val delegate: Transport,
    private val scope: CoroutineScope,
    private val onTimeout: suspend ForegroundProbeTransport.() -> Unit,
) : Transport by delegate {
    private var sequence = 0L
    private var deadline: Job? = null
    private var retired = false

    @Synchronized
    fun probe() {
        if (retired || deadline != null) return
        sequence++
        val id = RequestId.create("$PROBE_PREFIX$sequence")
        deadline =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                delay(PROBE_TIMEOUT_MS)
                if (claimTimeout(id)) onTimeout()
            }
        // WebSocketTransport.send enqueues synchronously. The deadline already covers the write.
        val request = JsonRpcRequest(id, MethodName("_ferngeist/ping"), JsonObject(emptyMap()))
        runCatching { delegate.send(TransportFrame.Single(request)) }
            .onFailure { clearDeadline() }
            .getOrThrow()
    }

    @Synchronized
    private fun claimTimeout(id: RequestId): Boolean {
        if (deadline == null || id.value != "$PROBE_PREFIX$sequence") return false
        deadline = null
        retired = true
        return true
    }

    override fun onFrame(handler: (TransportFrame) -> Unit) {
        delegate.onFrame { frame ->
            when (frame) {
                is TransportFrame.Single -> {
                    if (!consumeProbe(frame)) handler(frame)
                }

                is TransportFrame.Malformed -> {
                    handler(frame)
                }

                is TransportFrame.Batch -> {
                    val entries = frame.entries.filterNot { it is TransportFrame.Single && consumeProbe(it) }
                    if (entries.isNotEmpty()) handler(TransportFrame.Batch(entries))
                }
            }
        }
    }

    @Synchronized
    private fun consumeProbe(frame: TransportFrame.Single): Boolean {
        val id = ((frame.message as? JsonRpcResponse)?.id as? RequestId.StringId)?.value
        val probeReply = id?.startsWith(PROBE_PREFIX) == true
        if (!probeReply || id == "$PROBE_PREFIX$sequence") {
            clearDeadline()
        }
        return probeReply
    }

    @Synchronized
    fun retire() {
        retired = true
        clearDeadline()
    }

    private fun clearDeadline() {
        deadline?.cancel()
        deadline = null
    }
}
