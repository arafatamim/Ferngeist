package com.tamimarafat.ferngeist.acp.bridge.session

import com.agentclientprotocol.model.ContentBlock
import com.agentclientprotocol.model.MaybeUndefined
import com.tamimarafat.ferngeist.core.model.ChatCompaction
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.ChatNotice
import com.tamimarafat.ferngeist.core.model.TurnTiming
import com.tamimarafat.ferngeist.core.model.content
import com.tamimarafat.ferngeist.core.model.content.userContentBlocks
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionCompactionTest {
    private val runtime = SessionRuntime(sessionId = "ses_test", wallClock = { 9_000L })

    @Test
    fun `a compaction before any reply sits above the placeholder and a late echo stays one prompt`() =
        runTest {
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            compaction("c1", "in_progress")
            runtime.onEvent(
                AppSessionEvent.UserMessage(userContentBlocks("go", emptyList(), emptyList()), append = true),
            )
            text("reply")

            assertEquals(listOf("USER:go", "c1", "ASSISTANT:reply"), transcript())
        }

    @Test
    fun `a mid-reply compaction splits the reply, keeps its place and times only the last part`() =
        runTest {
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            text("before")
            compaction("c1", "in_progress")
            text("after")
            compaction("c1", "completed")
            runtime.onEvent(AppSessionEvent.TurnComplete("end_turn"), closesPrompt = true)

            assertEquals(listOf("USER:go", "ASSISTANT:before", "c1", "ASSISTANT:after"), transcript())
            assertEquals(ChatCompaction.COMPLETED, entry("c1").status)
            val (before, after) = replies()
            assertNull(before.turn)
            assertEquals(TurnTiming(messages().first().createdAt, 9_000L), after.turn)
        }

    @Test
    fun `a turn that ends on a compaction still times its reply`() =
        runTest {
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            text("done")
            compaction("c1", "completed")
            assertNull(replies().single().turn)
            runtime.onEvent(AppSessionEvent.TurnComplete("end_turn"), closesPrompt = true)

            assertEquals(TurnTiming(messages().first().createdAt, 9_000L), replies().single().turn)
        }

    @Test
    fun `patches keep omitted fields, clear on null and replace on a value`() =
        runTest {
            chunk("c1", "Kept ")
            chunk("c1", "context")
            chunk("c2", "other")
            assertEquals(ChatCompaction.IN_PROGRESS, entry("c1").status)
            assertEquals(listOf(ContentBlock.Text("Kept context")), entry("c1").summary)

            compaction("c1", "failed", error = MaybeUndefined.Value("boom"))
            assertEquals(listOf(ContentBlock.Text("Kept context")), entry("c1").summary)

            compaction("c1", "_vendor", summary = MaybeUndefined.Value(listOf(ContentBlock.Text("New"))))
            assertEquals("_vendor", entry("c1").status)
            assertEquals("boom", entry("c1").error)
            assertEquals(listOf(ContentBlock.Text("New")), entry("c1").summary)

            compaction("c1", "completed", summary = MaybeUndefined.Null, error = MaybeUndefined.Null)
            assertEquals(emptyList<ContentBlock>(), entry("c1").summary)
            assertNull(entry("c1").error)
            assertEquals(listOf("c1", "c2"), transcript())
        }

    @Test
    fun `a replay rebuilds compactions in order without starting a turn`() =
        runTest {
            compaction("stale", "completed")
            runtime.beginHydration()
            runtime.onEvent(
                AppSessionEvent.UserMessage(userContentBlocks("old", emptyList(), emptyList()), append = true),
            )
            text("first")
            compaction("c1", "completed")
            text("second")
            runtime.completeHydration()

            assertEquals(listOf("USER:old", "ASSISTANT:first", "c1", "ASSISTANT:second"), transcript())
            assertEquals(false, runtime.snapshot.value.isStreaming)
        }

    @Test
    fun `a notice stays in the transcript where it arrived and splits the reply`() =
        runTest {
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            text("before")
            runtime.onEvent(AppSessionEvent.Notice(ChatNotice(ChatNotice.WARNING, "Model changed")))
            text("after")

            assertEquals(listOf("USER:go", "ASSISTANT:before", "Model changed", "ASSISTANT:after"), transcript())
        }

    private suspend fun text(value: String) {
        runtime.onEvent(AppSessionEvent.AgentMessage(ContentBlock.Text(value)))
    }

    private suspend fun compaction(
        id: String,
        status: String,
        summary: MaybeUndefined<List<ContentBlock>> = MaybeUndefined.Undefined,
        error: MaybeUndefined<String> = MaybeUndefined.Undefined,
    ) {
        runtime.onEvent(AppSessionEvent.CompactionUpdated(id, status, summary, error))
    }

    private suspend fun chunk(
        id: String,
        value: String,
    ) {
        runtime.onEvent(AppSessionEvent.CompactionSummaryAppended(id, ContentBlock.Text(value)))
    }

    private fun messages() = runtime.snapshot.value.messages

    private fun replies() = messages().filter { it.role == ChatMessage.Role.ASSISTANT }

    private fun entry(id: String) = messages().mapNotNull { it.compaction }.single { it.id == id }

    private fun transcript() = messages().map { it.compaction?.id ?: it.notice?.title ?: "${it.role}:${it.content}" }
}
