package com.tamimarafat.ferngeist.acp.bridge.connection.callbacks

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.model.AgentCapabilities
import com.agentclientprotocol.model.ContentBlock
import com.agentclientprotocol.protocol.JsonRpcException
import com.agentclientprotocol.rpc.JsonRpcErrorCode
import com.tamimarafat.ferngeist.acp.bridge.session.SessionMessageReducer
import com.tamimarafat.ferngeist.acp.bridge.session.UserContent
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.SteerOutcome
import com.tamimarafat.ferngeist.core.model.content
import com.tamimarafat.ferngeist.core.model.content.userContentBlocks
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(UnstableApi::class)
class SessionSteeringTest {
    @Test
    fun steeringAdvertisedInInitializeMeta_reachesCapabilities() {
        val meta = Json.parseToJsonElement("""{"steering":{"supported":true},"other":1}""")

        assertTrue(AgentCapabilities().withSteeringMeta(meta).supportsSteering())
        assertFalse(AgentCapabilities().withSteeringMeta(null).supportsSteering())
        assertFalse(AgentCapabilities().withSteeringMeta(JsonObject(emptyMap())).supportsSteering())
    }

    @Test
    fun outcome_onlyInjectedAndStartedNewTurnCountAsTaken() {
        fun parse(json: String) = parseSteerOutcome(Json.parseToJsonElement(json))

        assertEquals(SteerOutcome.INJECTED, parse("""{"outcome":"injected"}"""))
        assertEquals(SteerOutcome.STARTED_NEW_TURN, parse("""{"outcome":"startedNewTurn"}"""))
        assertEquals(SteerOutcome.NOT_CONSUMED, parse("""{"outcome":"promptRequired","reason":"noRunningTurn"}"""))
        assertEquals(SteerOutcome.NOT_CONSUMED, parse("""{"outcome":"failed"}"""))
        assertEquals(SteerOutcome.NOT_CONSUMED, parse("null"))
    }

    @Test
    fun failure_onlyAnErrorReplyProvesThePromptWasNotTaken() {
        val refused = JsonRpcException(JsonRpcErrorCode.METHOD_NOT_FOUND.code, "no such method")

        assertEquals(SteerOutcome.NOT_CONSUMED, steerFailureOutcome(refused))
        assertEquals(SteerOutcome.UNCONFIRMED, steerFailureOutcome(IllegalStateException("socket closed")))
    }

    @Test
    fun params_carryPromptBlocksAndAskNotToStartATurn() {
        val params = steeringParams("s1", listOf(ContentBlock.Text("hi")))

        assertEquals("s1", params["sessionId"]!!.jsonPrimitive.content)
        assertEquals(
            "hi",
            params["prompt"]!!
                .jsonArray[0]
                .jsonObject["text"]!!
                .jsonPrimitive.content,
        )
        val steering = params["_meta"]!!.jsonObject["steering"]!!.jsonObject
        assertEquals("promptRequired", steering["idleBehavior"]!!.jsonPrimitive.content)
    }

    @Test
    fun steeredPrompt_closesTheReplySoFarAndLandsBelowIt() {
        val streaming =
            ChatMessage(
                id = "a",
                role = ChatMessage.Role.ASSISTANT,
                contentBlocks = listOf(ContentBlock.Text("")),
                isStreaming = true,
            )

        val messages =
            SessionMessageReducer.appendLocalUserMessage(
                listOf(streaming),
                UserContent(blocks = userContentBlocks("nudge", emptyList(), emptyList())),
                steered = true,
            )

        assertEquals(listOf("a", null), messages.map { if (it.role == ChatMessage.Role.USER) null else it.id })
        assertFalse(messages[0].isStreaming)
        assertEquals("nudge", messages[1].content)
    }
}
