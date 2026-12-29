package com.tamimarafat.ferngeist.acp.bridge.connection.wire

import com.agentclientprotocol.rpc.ACPJson
import com.agentclientprotocol.rpc.JsonRpcSuccessResponse
import com.tamimarafat.ferngeist.acp.bridge.connection.ScriptedTransport
import com.tamimarafat.ferngeist.acp.bridge.connection.SessionAttachRpc
import com.tamimarafat.ferngeist.acp.bridge.connection.SessionGateway
import com.tamimarafat.ferngeist.acp.bridge.connection.clientOver
import com.tamimarafat.ferngeist.acp.bridge.connection.installSdkClient
import com.tamimarafat.ferngeist.acp.bridge.connection.newGateway
import com.tamimarafat.ferngeist.acp.bridge.session.AppSessionEvent
import com.tamimarafat.ferngeist.acp.bridge.session.SessionBridge
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.encodeToJsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Permission requests as an agent sends them, and the client's JSON-RPC reply. */
class WirePermissionTest {
    private val transport =
        ScriptedTransport(mapOf("session/load" to listOf("""{"jsonrpc":"2.0","id":${'$'}ID,"result":{}}""")))

    private suspend fun SessionGateway.attached(sessionId: String) =
        attachSession(SessionAttachRpc.LOAD, sessionId, "/w") as SessionBridge

    private fun permissionRequest(
        id: Int,
        sessionId: String,
    ) = """{"jsonrpc":"2.0","id":$id,"method":"session/request_permission","params":{"sessionId":"$sessionId",""" +
        """"toolCall":{"toolCallId":"call","title":"Read"},""" +
        """"options":[{"optionId":"allow","name":"Allow","kind":"allow_once"}]}}"""

    private fun reply(id: Int): String? =
        transport.sentMessages
            .filterIsInstance<JsonRpcSuccessResponse>()
            .singleOrNull { ACPJson.encodeToJsonElement(it.id).toString() == "$id" }
            ?.result
            ?.toString()

    private fun SessionBridge.asked(): Boolean =
        events.replayCache.any { it is AppSessionEvent.ToolPermissionRequested }

    private fun SessionBridge.dismissed(): Boolean =
        events.replayCache.any { it is AppSessionEvent.ToolPermissionResolved }

    /** The SDK runs the agent's requests on its own handler thread. */
    private fun awaitReal(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (!done() && System.currentTimeMillis() < deadline) Thread.sleep(POLL_MS)
        check(done()) { "SDK handler work did not finish in time" }
    }

    @Test
    fun `cancelling a turn answers and dismisses only that session's permission`() =
        runTest {
            val gateway = newGateway()
            installSdkClient(gateway, clientOver(transport).also { it.protocol.start() })
            val cancelled = gateway.attached("s1")
            val other = gateway.attached("s2")
            transport.receive(permissionRequest(7, "s1"))
            transport.receive(permissionRequest(8, "s2"))
            awaitReal { cancelled.asked() && other.asked() }

            gateway.cancelSession("s1")

            awaitReal { reply(7) != null && cancelled.dismissed() }
            assertEquals("""{"outcome":{"outcome":"cancelled"}}""", reply(7))
            assertNull(reply(8))
            gateway.respondPermissionSelected("s2", "call", "allow")
            awaitReal { reply(8) != null }
            assertEquals("""{"outcome":{"outcome":"selected","optionId":"allow"}}""", reply(8))
        }

    private companion object {
        const val TIMEOUT_MS = 5_000L
        const val POLL_MS = 5L
    }
}
