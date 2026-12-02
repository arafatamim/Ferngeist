package com.tamimarafat.ferngeist.acp.bridge.session.persist

import com.agentclientprotocol.model.ContentBlock
import com.agentclientprotocol.model.EmbeddedResourceResource
import com.agentclientprotocol.model.ToolCallContent
import com.agentclientprotocol.model.ToolCallStatus
import com.agentclientprotocol.model.ToolKind
import com.tamimarafat.ferngeist.acp.bridge.session.AppSessionEvent
import com.tamimarafat.ferngeist.acp.bridge.session.CommandInfo
import com.tamimarafat.ferngeist.acp.bridge.session.SessionConfigOption
import com.tamimarafat.ferngeist.acp.bridge.session.SessionMode
import com.tamimarafat.ferngeist.acp.bridge.session.SessionPermissionOption
import com.tamimarafat.ferngeist.acp.bridge.session.SessionRuntime
import com.tamimarafat.ferngeist.acp.bridge.session.SessionSnapshot
import com.tamimarafat.ferngeist.core.common.blob.BlobCache
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.TurnStatus
import com.tamimarafat.ferngeist.core.model.content
import com.tamimarafat.ferngeist.core.model.text
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A runtime's state saved by one process and restored in the next. */
class SessionRuntimeRestoreTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun `a turn whose stream dropped restores as unresolved, not ended`() =
        runTest {
            val original = SessionRuntime(sessionId = "ses_test")
            original.onLocalPromptStarted("go", emptyList(), emptyList())
            original.onEvent(AppSessionEvent.AgentMessage(contentBlock = ContentBlock.Text("partial")))
            original.onEvent(AppSessionEvent.TurnComplete(AppSessionEvent.STOP_REASON_DROPPED), closesPrompt = true)

            val restored = SessionRuntime(sessionId = "ses_test").apply { restore(original.savedState()) }

            assertTrue("the agent may still run it; only an attach can say", restored.snapshot.value.turnUnresolved)
        }

    @Test
    fun embedded_reply_blob_survives_restore_without_bytes_in_saved_state() =
        runTest {
            val cache = BlobCache(temporary.root)
            val original = SessionRuntime(sessionId = "ses_test", blobCache = cache)
            val encoded = "c2VjcmV0LWZpbGUtY29udGVudA=="
            original.onEvent(
                AppSessionEvent.AgentMessage(
                    ContentBlock.Resource(
                        EmbeddedResourceResource.BlobResourceContents(
                            blob = encoded,
                            uri = "file:///report.bin",
                            mimeType = "application/octet-stream",
                        ),
                    ),
                ),
            )
            val saved = original.savedState()
            assertTrue(!saved.contains(encoded))
            val reopenedCache = BlobCache(temporary.root)
            val restored = SessionRuntime(sessionId = "ses_test", blobCache = reopenedCache)
            restored.restore(saved)
            val blob =
                restored.snapshot.value.messages
                    .last()
                    .segments
                    .last()
                    .cachedBlob!!
            assertEquals("secret-file-content", reopenedCache.use(blob.key!!) { it.readText() })
            assertEquals("report.bin", blob.name)
        }

    @Test
    fun a_restored_mid_turn_state_continues_exactly_like_the_saved_runtime() =
        runTest {
            val original = SessionRuntime(sessionId = "ses_test")
            listOf(
                AppSessionEvent.ModesUpdated(listOf(SessionMode("code", "Code")), currentModeId = "code"),
                AppSessionEvent.ConfigOptionsUpdated(
                    listOf(SessionConfigOption.BooleanOption(id = "fast", name = "Fast", currentValue = true)),
                ),
                AppSessionEvent.CommandsUpdated(listOf(CommandInfo("review", inputHint = "diff base"))),
                AppSessionEvent.UsageUpdated(totalTokens = 42),
            ).forEach { original.onEvent(it) }
            original.onLocalPromptStarted("go", emptyList(), emptyList())
            original.onEvent(AppSessionEvent.AgentThought(ContentBlock.Text("thinking")))
            original.onEvent(
                AppSessionEvent.ToolCallStarted(
                    "c1",
                    "edit",
                    ToolKind.EDIT,
                    ToolCallStatus.IN_PROGRESS,
                    content = listOf(ToolCallContent.Diff(path = "a.kt", newText = "new")),
                ),
            )

            val restored = SessionRuntime(sessionId = "ses_test")
            restored.restore(original.savedState())
            // A monotonic time mark cannot cross processes, so the restored turn is untimed; what the
            // gateway remembers is learnt by the attach a restore precedes. The process that ran the
            // turn died, so whether the agent still does is unresolved until that attach.
            val expected =
                original.snapshot.value.copy(turnStatusSince = null, dropsRepeatPrompts = null, turnUnresolved = true)
            assertEquals(expected, restored.snapshot.value)
            assertTrue(restored.snapshot.value.isStreaming)

            listOf(
                AppSessionEvent.ToolCallUpdated("c1", ToolCallStatus.COMPLETED, null, null),
                AppSessionEvent.AgentMessage(contentBlock = ContentBlock.Text("done")),
                AppSessionEvent.TurnComplete("end_turn", durationMs = 5_000L),
            ).forEach { event ->
                // The end answers the original's own prompt; a new process has none, so the gateway reports it.
                original.onEvent(event, closesPrompt = event is AppSessionEvent.TurnComplete)
                restored.onEvent(event)
            }
            // Segments the shared events created carry fresh random ids in each runtime, and the
            // completion sequence, time marks and attach knowledge are each runtime's own.
            assertEquals(original.snapshot.value.withoutLocalIds(), restored.snapshot.value.withoutLocalIds())
            assertEquals(
                ToolCallStatus.COMPLETED,
                restored.snapshot.value.messages
                    .toolCall("c1")
                    ?.status,
            )
        }

    @Test
    fun a_reply_saved_mid_stream_restores_as_one_segment_per_run() =
        runTest {
            val original = SessionRuntime(sessionId = "ses_test")
            original.onLocalPromptStarted("go", emptyList(), emptyList())
            listOf(
                "a",
                "b",
                "c",
            ).forEach { original.onEvent(AppSessionEvent.AgentMessage(contentBlock = ContentBlock.Text(it))) }

            val restored = SessionRuntime(sessionId = "ses_test")
            restored.restore(original.savedState())

            val reply =
                restored.snapshot.value.messages
                    .last()
            assertEquals(listOf("abc"), reply.segments.map { it.text })
            assertTrue(reply.isStreaming)
        }

    @Test
    fun a_restored_permission_prompt_waits_for_the_gateway_to_ask_again() =
        runTest {
            val original = SessionRuntime(sessionId = "ses_test")
            original.onLocalPromptStarted("go", emptyList(), emptyList())
            original.onEvent(AppSessionEvent.ToolCallStarted("c1", "rm", ToolKind.EXECUTE, ToolCallStatus.PENDING))
            val option = SessionPermissionOption("allow", "Allow")
            original.onEvent(AppSessionEvent.ToolPermissionRequested("c1", "r1", "rm", listOf(option)))

            val restored = SessionRuntime(sessionId = "ses_test")
            restored.restore(original.savedState())
            // The saved request died with the process: answering it would reach nobody.
            assertEquals(
                null,
                restored.snapshot.value.messages
                    .toolCall("c1")
                    ?.permissionOptions,
            )
            assertEquals(TurnStatus.WORKING, restored.snapshot.value.turnStatus)

            restored.onEvent(AppSessionEvent.ToolPermissionRequested("c1", "r2", "rm", listOf(option)))
            assertEquals(
                "r2",
                restored.snapshot.value.messages
                    .toolCall("c1")
                    ?.permissionRequestId,
            )
            assertEquals(TurnStatus.NEEDS_ATTENTION, restored.snapshot.value.turnStatus)
        }

    private fun List<ChatMessage>.toolCall(id: String) =
        flatMap { it.segments }.firstNotNullOfOrNull { segment -> segment.toolCall?.takeIf { it.toolCallId == id } }

    private fun SessionSnapshot.withoutLocalIds() =
        copy(
            turnCompletionSequence = 0,
            turnStatusSince = null,
            turnSettledAt = null,
            dropsRepeatPrompts = null,
            messages = messages.map { m -> m.copy(segments = m.segments.map { it.copy(id = "") }.toPersistentList()) },
        )
}
