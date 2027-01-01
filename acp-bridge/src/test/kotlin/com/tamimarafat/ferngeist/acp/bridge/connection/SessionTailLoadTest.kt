package com.tamimarafat.ferngeist.acp.bridge.connection

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.model.AgentCapabilities
import com.agentclientprotocol.model.ContentBlock
import com.agentclientprotocol.model.ToolCallStatus
import com.agentclientprotocol.rpc.ACPJson
import com.agentclientprotocol.rpc.JsonRpcRequest
import com.tamimarafat.ferngeist.acp.bridge.connection.transport.InBandReplayNotices
import com.tamimarafat.ferngeist.acp.bridge.facade.ChatOpening
import com.tamimarafat.ferngeist.acp.bridge.facade.SessionLoadCoordinator
import com.tamimarafat.ferngeist.acp.bridge.facade.SessionLoadOutcome
import com.tamimarafat.ferngeist.acp.bridge.session.AppSessionEvent
import com.tamimarafat.ferngeist.acp.bridge.session.SessionBridge
import com.tamimarafat.ferngeist.acp.bridge.session.SessionRuntime
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.content
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The gateway's tail loading, played on the wire as ferngeist-acp-gateway docs/api.md, "Tail loading", has it. */
class SessionTailLoadTest {
    private val transport = ScriptedTransport(emptyMap())

    private suspend fun request(
        method: String,
        index: Int = 0,
    ): JsonRpcRequest {
        fun sent() = transport.sentMessages.filterIsInstance<JsonRpcRequest>().filter { it.method.name == method }
        withTimeout(WAIT_MS) { while (sent().size <= index) delay(POLL_MS) }
        return sent()[index]
    }

    private fun reply(
        request: JsonRpcRequest,
        result: String,
    ) = transport.receive("""{"jsonrpc":"2.0","id":${ACPJson.encodeToJsonElement(request.id)},"result":$result}""")

    private fun update(update: String) =
        transport.receive("""{"jsonrpc":"2.0","method":"session/update","params":${params(update)}}""")

    private fun params(update: String) = """{"sessionId":"s1","update":$update}"""

    private fun chunk(
        kind: String,
        text: String,
    ) = """{"sessionUpdate":"$kind","content":{"type":"text","text":"$text"}}"""

    private fun user(text: String) = chunk("user_message_chunk", text)

    private fun agent(text: String) = chunk("agent_message_chunk", text)

    private fun title(title: String) = """{"sessionUpdate":"session_info_update","title":"$title"}"""

    private val plan =
        """{"sessionUpdate":"plan","entries":[{"content":"step","priority":"high","status":"pending"}]}"""

    private fun page(
        before: Int,
        hasMore: Boolean,
        vararg updates: String,
    ) = """{"updates":[${updates.joinToString { params(it) }}],"before":$before,"hasMore":$hasMore,"gap":false}"""

    private fun gateway(): SessionGateway =
        newGateway().also { gateway ->
            installSdkClient(gateway, clientOver(InBandReplayNotices(transport)).apply { protocol.start() })
        }

    /** A load cut short: what came before the reset, then the state and the newest turn. */
    private suspend fun SessionGateway.openTail(): SessionBridge =
        coroutineScope {
            val attach = async { attachSession(SessionAttachRpc.LOAD, "s1", "/w") }
            val load = request("session/load")
            update(user("discarded"))
            transport.receive(
                """{"jsonrpc":"2.0","method":"_ferngeist/load_reset",""" +
                    """"params":{"sessionId":"s1","updates":4,"bytes":400}}""",
            )
            listOf(plan, title("New"), user("q2"), agent("a2")).forEach(::update)
            reply(
                load,
                """{"_meta":{"ferngeist/history":{"before":9,"hasMore":true},""" +
                    """"ferngeist/catchUp":{"epoch":"e1","turnActive":false,"gap":true}}}""",
            )
            attach.await() as SessionBridge
        }

    private fun SessionBridge.transcript() = snapshot.value.messages.map { it.role to it.content }

    private fun JsonRpcRequest.field(name: String) = (params as JsonObject)[name]

    @Test
    fun `a tail load asks for the newest turns and keeps only what follows the reset`() =
        runBlocking {
            val bridge = gateway().openTail()

            val meta = request("session/load").field("_meta")!!.jsonObject
            assertEquals(
                "20",
                meta
                    .getValue("ferngeist/tail")
                    .jsonObject
                    .getValue("turns")
                    .jsonPrimitive.content,
            )
            // No discarded update, and no bubble for the plan sent ahead of the turns as state.
            assertEquals(listOf(ME to "q2", AGENT to "a2"), bridge.transcript())
            assertEquals("New", bridge.snapshot.value.title)
            assertTrue(bridge.snapshot.value.hasOlderHistory)
        }

    @Test
    fun `pages are read until a turn opens, join what they split and keep the current state`() =
        runBlocking {
            val gateway = gateway()
            val bridge = gateway.openTail()

            val load = async { gateway.loadOlderHistory("s1") }
            val first = request("_ferngeist/history", 0)
            reply(
                first,
                page(
                    6,
                    true,
                    agent("lo"),
                    """{"sessionUpdate":"tool_call_update","toolCallId":"t1","status":"completed"}""",
                ),
            )
            val second = request("_ferngeist/history", 1)
            reply(
                second,
                page(
                    2,
                    false,
                    title("Old"),
                    user("q1"),
                    """{"sessionUpdate":"tool_call","toolCallId":"t1","title":"Read","kind":"read","status":"pending"}""",
                    agent("Hel"),
                ),
            )

            assertTrue(load.await())
            assertEquals(listOf("9", "6"), listOf(first, second).map { it.field("before")!!.jsonPrimitive.content })
            assertEquals("e1", first.field("epoch")!!.jsonPrimitive.content)
            assertEquals(listOf(ME to "q1", AGENT to "Hello", ME to "q2", AGENT to "a2"), bridge.transcript())
            val call =
                bridge.snapshot.value.messages
                    .flatMap { it.segments }
                    .mapNotNull { it.toolCall }
                    .single()
            assertEquals("Read" to ToolCallStatus.COMPLETED, call.title to call.status)
            assertEquals("New", bridge.snapshot.value.title)
            assertFalse(bridge.snapshot.value.hasOlderHistory)
        }

    @Test
    fun `a gap loads the whole chat again without asking for a tail`() =
        runBlocking {
            val gateway = gateway()
            val bridge = gateway.openTail()

            val load = async { gateway.loadOlderHistory("s1") }
            reply(request("_ferngeist/history"), """{"updates":[],"before":0,"hasMore":false,"gap":true}""")
            val full = request("session/load", 1)
            listOf(user("q1"), agent("a1"), user("q2"), agent("a2")).forEach(::update)
            reply(full, "{}")

            assertTrue(load.await())
            assertNull(full.field("_meta"))
            assertEquals(listOf(ME to "q1", AGENT to "a1", ME to "q2", AGENT to "a2"), bridge.transcript())
            assertFalse(bridge.snapshot.value.hasOlderHistory)
        }

    @Test
    fun `a replay that never committed is loaded again, not caught up`() =
        runBlocking {
            val runtime = SessionRuntime("s1")
            runtime.catchUpFrom("e1")
            runtime.beginHydration()
            runtime.onEvent(AppSessionEvent.AgentMessage(ContentBlock.Text("half")), updateSeq = 3)

            assertNull(runtime.catchUpFrom("e1"))
        }

    @OptIn(UnstableApi::class)
    @Test
    fun `a load its transport dropped is not a failure`() =
        runBlocking {
            val connection = newConnection()
            val client = clientOver(InBandReplayNotices(transport)).apply { protocol.start() }
            installSdkClient(connection.sessions, client)
            val coordinator =
                SessionLoadCoordinator(
                    connectionManager = connection,
                    opening = ChatOpening(serverId = "server", sessionId = "s1", cwd = "/w"),
                    currentCapabilitiesProvider = { AgentCapabilities(loadSession = true) },
                    onAttachBridge = {},
                    onSessionReady = {},
                    onReplayProgress = {},
                )

            val load = async { coordinator.run() }
            request("session/load")
            transport.drop()

            assertEquals(SessionLoadOutcome.Dropped(client), withTimeout(WAIT_MS) { load.await() })
        }

    private companion object {
        val ME = ChatMessage.Role.USER
        val AGENT = ChatMessage.Role.ASSISTANT
        const val WAIT_MS = 5_000L
        const val POLL_MS = 5L
    }
}
