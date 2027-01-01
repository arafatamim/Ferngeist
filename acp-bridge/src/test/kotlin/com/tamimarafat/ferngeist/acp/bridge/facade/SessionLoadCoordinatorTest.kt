package com.tamimarafat.ferngeist.acp.bridge.facade

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.model.AgentCapabilities
import com.agentclientprotocol.rpc.ACPJson
import com.agentclientprotocol.rpc.JsonRpcRequest
import com.tamimarafat.ferngeist.acp.bridge.connection.ScriptedTransport
import com.tamimarafat.ferngeist.acp.bridge.connection.clientOver
import com.tamimarafat.ferngeist.acp.bridge.connection.installSdkClient
import com.tamimarafat.ferngeist.acp.bridge.connection.newConnection
import com.tamimarafat.ferngeist.acp.bridge.connection.transport.InBandReplayNotices
import com.tamimarafat.ferngeist.core.model.ReplayProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.encodeToJsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionLoadCoordinatorTest {
    private val transport = ScriptedTransport(emptyMap())
    private val progress = mutableListOf<ReplayProgress?>()

    @OptIn(UnstableApi::class)
    private fun CoroutineScope.startLoad(): Deferred<SessionLoadOutcome> {
        val connection = newConnection()
        val client = clientOver(InBandReplayNotices(transport)).also { it.protocol.start() }
        installSdkClient(connection.sessions, client)
        val coordinator =
            SessionLoadCoordinator(
                connectionManager = connection,
                opening = ChatOpening(serverId = "server", sessionId = "s1", cwd = "/w"),
                currentCapabilitiesProvider = { AgentCapabilities(loadSession = true) },
                onAttachBridge = {},
                onSessionReady = {},
                onReplayProgress = { progress += it },
            )
        return async { coordinator.run() }
    }

    private suspend fun awaitProgress(reached: (ReplayProgress) -> Boolean) =
        withTimeout(5_000) { while (progress.none { it != null && reached(it) }) delay(10) }

    private fun chunk(kind: String) =
        transport.receive(
            """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1",""" +
                """"update":{"sessionUpdate":"$kind","content":{"type":"text","text":"hi"}}}}""",
        )

    private fun notice(
        method: String,
        params: String,
    ) = transport.receive("""{"jsonrpc":"2.0","method":"$method","params":{"sessionId":"s1",$params}}""")

    @Test
    fun `a load reports the replay as it arrives, then that none is running`() =
        runBlocking {
            val load = startLoad()
            awaitProgress { it.messages == 0 }
            chunk("user_message_chunk")
            awaitProgress { it.messages == 1 }
            chunk("agent_message_chunk")
            awaitProgress { it.messages == 2 }
            val request = transport.sentMessages.filterIsInstance<JsonRpcRequest>().single()
            transport.receive("""{"jsonrpc":"2.0","id":${ACPJson.encodeToJsonElement(request.id)},"result":{}}""")

            assertEquals(SessionLoadOutcome.Attached, load.await())
            // No total from the gateway, so no percentage.
            assertEquals(listOf(ReplayProgress(0), ReplayProgress(1), ReplayProgress(2), null), progress)
        }

    @Test
    fun `a load cut short fills toward the total over what is kept, and a drop clears it`() =
        runBlocking {
            val load = startLoad()
            awaitProgress { it.messages == 0 }
            chunk("user_message_chunk")
            notice("_ferngeist/load_reset", """"updates":2,"bytes":200""")
            chunk("user_message_chunk")
            awaitProgress { it.percent == 50 }
            chunk("agent_message_chunk")
            awaitProgress { it.percent == 100 }
            // One more than announced: the bar stays full.
            chunk("user_message_chunk")
            awaitProgress { it.messages == 3 }

            assertEquals(listOf(50, 100), progress.mapNotNull { it?.percent }.filter { it > 0 }.distinct())
            transport.drop()
            load.await()
            assertNull(progress.last())
        }

    @Test
    fun `a chat the gateway restores itself fills from the start`() =
        runBlocking {
            val load = startLoad()
            awaitProgress { it.messages == 0 }
            notice("_ferngeist/resumed", """"replayedFrames":4""")
            chunk("user_message_chunk")
            awaitProgress { it.percent == 25 }

            load.cancel()
        }
}
