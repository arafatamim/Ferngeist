@file:OptIn(com.agentclientprotocol.annotations.UnstableApi::class)

package com.tamimarafat.ferngeist.acp.bridge.session

import com.agentclientprotocol.client.ClientSession
import com.agentclientprotocol.common.Event
import com.agentclientprotocol.model.ContentBlock
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpSessionRegistry
import com.tamimarafat.ferngeist.acp.bridge.connection.gatewayField
import com.tamimarafat.ferngeist.acp.bridge.connection.newConnection
import com.tamimarafat.ferngeist.core.model.PromptExtras
import com.tamimarafat.ferngeist.core.model.SessionHint
import com.tamimarafat.ferngeist.core.model.SessionHintProvider
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionBridgeHintTest {
    private val hintBody = "charts exist"

    private val provider =
        object : SessionHintProvider {
            override val hint: String = hintBody
        }

    @Test
    fun first_prompt_of_an_empty_session_sends_the_hint_before_the_user_blocks() =
        runTest {
            val sent = mutableListOf<List<ContentBlock>>()
            val bridge = bridgeSendingTo(sent, provider)

            bridge.sendPrompt("hello", emptyList(), emptyList(), clientId = null, extras = PromptExtras())

            assertEquals(
                listOf(ContentBlock.Text(SessionHint.wrap(hintBody)), ContentBlock.Text("hello")),
                sent.single(),
            )
        }

    @Test
    fun second_prompt_of_a_session_sends_no_hint() =
        runTest {
            val sent = mutableListOf<List<ContentBlock>>()
            val bridge = bridgeSendingTo(sent, provider)

            bridge.sendPrompt("hello", emptyList(), emptyList(), clientId = null, extras = PromptExtras())
            bridge.sendPrompt("again", emptyList(), emptyList(), clientId = null, extras = PromptExtras())

            assertEquals(listOf(ContentBlock.Text("again")), sent[1])
        }

    @Test
    fun session_with_an_earlier_user_message_sends_no_hint() =
        runTest {
            val sent = mutableListOf<List<ContentBlock>>()
            val bridge = bridgeSendingTo(sent, provider)
            bridge.runtime.onLocalPromptStarted("earlier", emptyList(), emptyList())

            bridge.sendPrompt("hello", emptyList(), emptyList(), clientId = null, extras = PromptExtras())

            assertEquals(listOf(ContentBlock.Text("hello")), sent.single())
        }

    @Test
    fun a_slash_command_goes_out_alone_and_the_next_prose_prompt_carries_the_hint() =
        runTest {
            val sent = mutableListOf<List<ContentBlock>>()
            val bridge = bridgeSendingTo(sent, provider)

            bridge.sendPrompt("/compact", emptyList(), emptyList(), clientId = null, extras = PromptExtras())
            bridge.sendPrompt("hello", emptyList(), emptyList(), clientId = null, extras = PromptExtras())

            assertEquals(listOf(ContentBlock.Text("/compact")), sent[0])
            assertEquals(
                listOf(ContentBlock.Text(SessionHint.wrap(hintBody)), ContentBlock.Text("hello")),
                sent[1],
            )
        }

    @Test
    fun without_a_hint_provider_the_first_prompt_carries_only_the_user_blocks() =
        runTest {
            val sent = mutableListOf<List<ContentBlock>>()
            val bridge = bridgeSendingTo(sent, hintProvider = null)

            bridge.sendPrompt("hello", emptyList(), emptyList(), clientId = null, extras = PromptExtras())

            assertEquals(listOf(ContentBlock.Text("hello")), sent.single())
        }

    /** A real bridge and registry; only the SDK session's prompt is mocked, to read the wire blocks. */
    private fun bridgeSendingTo(
        sent: MutableList<List<ContentBlock>>,
        hintProvider: SessionHintProvider?,
    ): SessionBridge {
        val connection = newConnection()
        val session =
            mockk<ClientSession> {
                coEvery { prompt(capture(sent), any()) } returns emptyFlow<Event>()
            }
        val bridge = SessionBridge("s1", connection, SessionRuntime("s1"), hintProvider = hintProvider)
        val registry = gatewayField(connection.sessions, "sessionRegistry") as AcpSessionRegistry
        registry.storeBridge("s1", bridge)
        registry.storeSdkSession("s1", session)
        return bridge
    }
}
