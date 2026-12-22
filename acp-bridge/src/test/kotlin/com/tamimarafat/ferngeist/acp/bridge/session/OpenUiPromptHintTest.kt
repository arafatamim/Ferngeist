package com.tamimarafat.ferngeist.acp.bridge.session

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.model.ContentBlock
import com.agentclientprotocol.model.SessionUpdate
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpConnection
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpSessionUpdateMapper
import com.tamimarafat.ferngeist.acp.bridge.connection.SessionGateway
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.PromptExtras
import com.tamimarafat.ferngeist.core.model.content
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(UnstableApi::class)
class OpenUiPromptHintTest {
    @Test
    fun `first prompt hint preserves the user text and includes the openui contract`() {
        val hinted = "compare these runs".withOpenUiHint()

        assertTrue(hinted.startsWith("compare these runs\n\n"))
        assertTrue(hinted.contains(OPENUI_HINT_START))
        assertTrue(hinted.contains("\"type\":\"chart\""))
        assertTrue(hinted.contains("\"type\":\"architecture\""))
        assertTrue(hinted.contains("\"type\":\"suggested_replies\""))
        assertEquals("compare these runs", hinted.withoutOpenUiHint())
    }

    @Test
    fun `a prompt that is only the hint strips back to nothing`() {
        assertEquals("", "".withOpenUiHint().withoutOpenUiHint())
    }

    @Test
    fun `hint text already inside a user prompt is untouched when no hint was appended`() {
        val original = "example: $OPENUI_HINT_START not a hint"

        assertEquals(original, original.withoutOpenUiHint())
    }

    @Test
    fun `echoed prompt blocks drop the hint without dropping visible attachments`() {
        val image = ContentBlock.Image(data = "aGVsbG8=", mimeType = "image/png")
        val echoed =
            listOf(
                ContentBlock.Text("hello\n\n$OPENUI_HINT"),
                image,
            )

        val cleaned = echoed.withoutOpenUiHint()

        assertEquals(listOf(ContentBlock.Text("hello"), image), cleaned)
        assertFalse(cleaned.any { it is ContentBlock.Text && it.text.contains(OPENUI_HINT_START) })
    }

    @Test
    fun `only the first bridge prompt carries the hint and the local bubble keeps the user text`() =
        runTest {
            val connection = mockk<AcpConnection>()
            val gateway = mockk<SessionGateway>(relaxed = true)
            every { connection.sessions } returns gateway
            val sent = mutableListOf<List<ContentBlock>>()
            coEvery { gateway.sendSessionMessage(any(), any(), any()) } coAnswers {
                sent += secondArg<List<ContentBlock>>()
            }
            val bridge = SessionBridge("s1", connection)

            bridge.sendPrompt("first", emptyList(), emptyList(), "c1", PromptExtras())
            bridge.sendPrompt("second", emptyList(), emptyList(), "c2", PromptExtras())

            assertEquals(2, sent.size)
            val firstText = sent[0].filterIsInstance<ContentBlock.Text>().joinToString("") { it.text }
            val secondText = sent[1].filterIsInstance<ContentBlock.Text>().joinToString("") { it.text }
            assertTrue(firstText.contains(OPENUI_HINT))
            assertEquals("second", secondText)
            val messages = bridge.snapshot.value.messages
            val localFirst = messages.first { it.role == ChatMessage.Role.USER }
            assertEquals("first", localFirst.content)
        }

    @Test
    fun `a replayed user message chunk has the hint stripped before it reaches the reducer`() {
        val event =
            AcpSessionUpdateMapper.mapSessionUpdateToEvent(
                SessionUpdate.UserMessageChunk(content = ContentBlock.Text("hello\n\n$OPENUI_HINT")),
            )

        assertTrue(event is AppSessionEvent.UserMessage)
        assertEquals(
            listOf(ContentBlock.Text("hello")),
            (event as AppSessionEvent.UserMessage).contentBlocks,
        )
    }
}
