package com.tamimarafat.ferngeist.acp.bridge.connection

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.client.ClientInfo
import com.agentclientprotocol.model.ContentBlock
import com.agentclientprotocol.model.MaybeUndefined
import com.agentclientprotocol.model.SessionUpdate
import com.agentclientprotocol.rpc.ACPJson
import com.tamimarafat.ferngeist.acp.bridge.connection.transport.ferngeistClientCapabilities
import com.tamimarafat.ferngeist.acp.bridge.session.AppSessionEvent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** What an agent is told Ferngeist supports, and what its updates then become. */
@OptIn(UnstableApi::class)
class NoticeAndCompactionWireTest {
    @Test
    fun `initialize advertises notices and compaction`() =
        runTest {
            val reply = """{"jsonrpc":"2.0","id":${'$'}ID,"result":{"protocolVersion":1}}"""
            val transport = ScriptedTransport(mapOf("initialize" to listOf(reply)))
            val client = clientOver(transport).also { it.protocol.start() }

            client.initialize(ClientInfo(capabilities = ferngeistClientCapabilities()))

            val session =
                transport.sentParams
                    .single()!!
                    .jsonObject
                    .getValue("clientCapabilities")
                    .jsonObject
                    .getValue("session")
                    .jsonObject
            assertEquals(JsonObject(emptyMap()), session["notices"])
            assertEquals(JsonObject(emptyMap()), session["compaction"])
        }

    @Test
    fun `a notice keeps an unknown severity`() {
        val event = map("""{"sessionUpdate":"notice","severity":"_vendor","title":"Heads up"}""")

        val notice = (event as AppSessionEvent.Notice).notice
        assertEquals(listOf("_vendor", "Heads up", null), listOf(notice.severity, notice.title, notice.description))
    }

    @Test
    fun `a compaction update keeps omitted, null and concrete fields apart`() {
        val event =
            map("""{"sessionUpdate":"compaction_update","compactionId":"c1","status":"failed","summary":null}""")

        assertEquals(
            AppSessionEvent.CompactionUpdated("c1", "failed", summary = MaybeUndefined.Null),
            event,
        )
    }

    @Test
    fun `a summary chunk maps to one more block`() {
        val event =
            map(
                """{"sessionUpdate":"compaction_summary_chunk","compactionId":"c1",""" +
                    """"content":{"type":"text","text":"Retained"}}""",
            )

        assertEquals(
            AppSessionEvent.CompactionSummaryAppended("c1", ContentBlock.Text("Retained")),
            event,
        )
    }

    private fun map(json: String): AppSessionEvent? =
        AcpSessionUpdateMapper.mapSessionUpdateToEvent(ACPJson.decodeFromString(SessionUpdate.serializer(), json))
}
