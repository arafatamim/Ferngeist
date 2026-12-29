package com.tamimarafat.ferngeist.acp.bridge.connection

import com.tamimarafat.ferngeist.core.model.PromptExtras
import com.tamimarafat.ferngeist.core.model.SessionHint
import com.tamimarafat.ferngeist.core.model.SessionHintProvider
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** Where the client's hint goes on the wire, by what the agent advertises. */
class SessionSystemPromptTest {
    private val hint = SessionHint.wrap("charts exist")

    private val provider =
        object : SessionHintProvider {
            override val hint: String = "charts exist"
        }

    private fun reply(result: String) = listOf("""{"jsonrpc":"2.0","id":${'$'}ID,"result":$result}""")

    private fun agent(sessionCapabilities: String) =
        ScriptedTransport(
            mapOf(
                "initialize" to
                    reply(
                        """{"protocolVersion":1,"agentCapabilities":""" +
                            """{"loadSession":true,"sessionCapabilities":$sessionCapabilities}}""",
                    ),
                "session/new" to reply("""{"sessionId":"new"}"""),
                "session/load" to reply("{}"),
                "session/resume" to reply("{}"),
                "session/prompt" to reply("""{"stopReason":"end_turn"}"""),
            ),
        )

    private suspend fun connectionTo(transport: ScriptedTransport): AcpConnection {
        val connection = newConnection(hintProvider = provider)
        installSdkClient(connection.sessions, clientOver(transport).also { it.protocol.start() })
        connection.initialize()
        return connection
    }

    private fun ScriptedTransport.paramsOf(method: String): List<JsonObject> =
        sentMethods.indices.filter { sentMethods[it] == method }.map { sentParams[it]!!.jsonObject }

    private fun JsonObject.systemPrompt(): Pair<String, String>? =
        get("systemPrompt")?.jsonObject?.let { prompt ->
            val block = prompt.getValue("content").jsonArray.single()
            prompt.string("mode") to block.jsonObject.string("text")
        }

    private fun JsonObject.promptTexts(): List<String> =
        getValue("prompt").jsonArray.map { it.jsonObject.string("text") }

    private fun JsonObject.string(key: String): String = getValue(key).jsonPrimitive.content

    @Test
    fun `an agent that takes a system prompt gets the hint on new, load and resume, never in a prompt`() =
        runTest {
            val transport = agent("""{"systemPrompt":{},"resume":{}}""")
            val connection = connectionTo(transport)

            val created = connection.sessions.createSession("/w")!!
            connection.sessions.attachSession(SessionAttachRpc.LOAD, "loaded", "/w")
            connection.sessions.attachSession(SessionAttachRpc.RESUME, "resumed", "/w")
            created.sendPrompt("hello", emptyList(), emptyList(), clientId = null, extras = PromptExtras())

            listOf("session/new", "session/load", "session/resume").forEach { method ->
                assertEquals(method, "append" to hint, transport.paramsOf(method).single().systemPrompt())
            }
            assertEquals(listOf("hello"), transport.paramsOf("session/prompt").single().promptTexts())
        }

    @Test
    fun `an agent that takes none gets no systemPrompt field and the hint in its first prompt`() =
        runTest {
            val transport = agent("""{"resume":{}}""")
            val connection = connectionTo(transport)

            val created = connection.sessions.createSession("/w")!!
            connection.sessions.attachSession(SessionAttachRpc.LOAD, "loaded", "/w")
            connection.sessions.attachSession(SessionAttachRpc.RESUME, "resumed", "/w")
            created.sendPrompt("hello", emptyList(), emptyList(), clientId = null, extras = PromptExtras())

            listOf("session/new", "session/load", "session/resume").forEach { method ->
                assertEquals(method, null, transport.paramsOf(method).single().systemPrompt())
            }
            assertEquals(listOf(hint, "hello"), transport.paramsOf("session/prompt").single().promptTexts())
        }

    @Test
    fun `the catch-up resume and the load refilling its gap carry the system prompt`() =
        runTest {
            val transport = agent("""{"systemPrompt":{},"resume":{}}""")
            val connection = connectionTo(transport)
            connection.sessions.createSession("/w", epoch = "e1")
            connection.sessions.detachAllSessions()

            // A reply without the gateway's catch-up block reads as a gap, which a load refills.
            connection.sessions.attachSession(SessionAttachRpc.LOAD, "new", "/w", epoch = "e1")

            assertEquals("append" to hint, transport.paramsOf("session/resume").single().systemPrompt())
            assertEquals("append" to hint, transport.paramsOf("session/load").single().systemPrompt())
        }
}
