package com.tamimarafat.ferngeist.acp.bridge.connection.transport

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.client.Client
import com.agentclientprotocol.protocol.Protocol
import com.agentclientprotocol.protocol.ProtocolOptions
import com.agentclientprotocol.rpc.TransportFrame
import com.agentclientprotocol.transport.Transport
import com.agentclientprotocol.transport.WebSocketTransport
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpDiagnosticsStore
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpTransportListener
import com.tamimarafat.ferngeist.acp.bridge.connection.catchup.onRemoteTurnEnded
import com.tamimarafat.ferngeist.acp.bridge.connection.gateway.onRemoteResumed
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.url
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference

// Bounds the WebSocket upgrade handshake. Without this, a peer that accepts
// the TCP socket but never completes the upgrade (or a dead agent behind a
// gateway) parks connect() forever — the initialize()/listSessions() timeouts
// never get reached because they run after the handshake.
private const val WEB_SOCKET_CONNECT_TIMEOUT_MS = 30_000L
private const val MILLIS_PER_SECOND = 1_000L

/** Opens the ACP WebSocket, bounded by [WEB_SOCKET_CONNECT_TIMEOUT_MS]. */
private suspend fun HttpClient.openWebSocket(wsUrl: String): DefaultClientWebSocketSession {
    // The handshake is bounded by WEB_SOCKET_CONNECT_TIMEOUT_MS. The
    // TimeoutCancellationException is converted into a plain IOException here so
    // connectInternal's catch treats it as a real connection failure (it rethrows
    // bare CancellationExceptions, which would otherwise cancel the caller before
    // it can clear the connecting spinner).
    return try {
        withTimeout(WEB_SOCKET_CONNECT_TIMEOUT_MS) {
            webSocketSession {
                url(wsUrl)
            }
        }
    } catch (_: TimeoutCancellationException) {
        // Deliberately NOT chaining the TimeoutCancellationException as the cause:
        // isCancellationLikeError() scans the cause chain for CancellationException
        // and would otherwise downgrade this to a silent disconnect instead of a
        // surfaced failure with reconnect.
        throw IOException(
            "Connection timed out after ${WEB_SOCKET_CONNECT_TIMEOUT_MS / MILLIS_PER_SECOND}s. " +
                "The server accepted the connection but did not complete the handshake.",
        )
    }
}

/** Owns the socket, SDK client and generation checks for protocol callbacks. */
internal class AcpSocket(
    private val httpClient: HttpClient,
    private val scope: CoroutineScope,
    private val listener: AcpTransportListener,
    private val diagnosticsStore: AcpDiagnosticsStore,
    private val onTermination: suspend (() -> Unit, Throwable?) -> Unit,
    private val onConnected: () -> Unit,
) {
    var client: Client? = null
        private set
    private val inbound = MutableStateFlow(0L)

    /**
     * Frames received on every connection this socket has opened. An attach waits on it to
     * tell a slow load from a dead one: the SDK holds a load's updates until its reply.
     */
    val inboundFrames: StateFlow<Long> get() = inbound

    /** [transport], counting every frame it receives into [inboundFrames]. */
    fun counting(transport: Transport): Transport =
        object : Transport by transport {
            override fun onFrame(handler: (TransportFrame) -> Unit) {
                transport.onFrame { frame ->
                    inbound.update { it + 1 }
                    handler(frame)
                }
            }
        }

    // The transport itself identifies the generation. Only one of timeout, error,
    // close or intentional teardown can claim it.
    private val active = AtomicReference<ForegroundProbeTransport?>()

    /** Opens the socket and starts its ACP protocol before announcing the connection. */
    @OptIn(UnstableApi::class)
    suspend fun establishSession(
        wsUrl: String,
        resetState: () -> Unit,
        diagnosticsUrl: String = wsUrl,
    ): Boolean {
        diagnosticsStore.startConnect(diagnosticsUrl)
        val webSocketSession = httpClient.openWebSocket(wsUrl)
        val protocol = startProtocol(webSocketSession, resetState)
        client = Client(protocol)
        onConnected()
        return true
    }

    private fun startProtocol(
        webSocketSession: DefaultClientWebSocketSession,
        resetState: () -> Unit,
    ): Protocol {
        // NOTE: Manual transport/Protocol setup instead of the SDK's
        // HttpClient.acpProtocolOnClientWebSocket() because Protocol.transport
        // is private — we need onError/onClose for reconnection.
        // Switch to the extension if a future SDK exposes Protocol.transport publicly.
        val wire = WebSocketTransport(parentScope = webSocketSession, wss = webSocketSession)
        val transport =
            ForegroundProbeTransport(wire, scope) {
                val error = IOException("No response to foreground connection check within 2 seconds.")
                handleTermination(this, resetState, error)
            }
        active.getAndSet(transport)?.retire()
        val protocol =
            Protocol(
                parentScope = webSocketSession,
                transport = counting(AuthStatusCapabilityTransport(SessionConfigCapabilityTransport(transport))),
                options = ProtocolOptions(protocolDebugName = "FerngeistACP"),
            )
        transport.onError { error -> scope.launch { handleTermination(transport, resetState, error) } }
        transport.onClose { scope.launch { handleTermination(transport, resetState) } }
        protocol.onRemoteTurnEnded(listener::onRemoteTurnEnded)
        protocol.onRemoteResumed(listener::onRemoteResumed)
        protocol.start()
        return protocol
    }

    private suspend fun handleTermination(
        transport: ForegroundProbeTransport,
        resetState: () -> Unit,
        error: Throwable? = null,
    ) {
        if (!active.compareAndSet(transport, null)) return
        transport.retire()
        onTermination(resetState, error)
    }

    fun probe() {
        runCatching { active.get()?.probe() }.onFailure {
            diagnosticsStore.appendError("connection", it.message ?: "Unable to send foreground connection check.")
        }
    }

    fun close() {
        active.getAndSet(null)?.retire()
        runCatching { client?.protocol?.close() }
        client = null
    }
}
