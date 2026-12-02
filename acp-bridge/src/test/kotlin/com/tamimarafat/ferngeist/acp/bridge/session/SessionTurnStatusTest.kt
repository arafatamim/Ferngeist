package com.tamimarafat.ferngeist.acp.bridge.session

import com.agentclientprotocol.model.ContentBlock
import com.tamimarafat.ferngeist.core.model.ChatElicitationRequest
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.TurnStatus
import com.tamimarafat.ferngeist.core.model.content
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.TimeSource

class SessionTurnStatusTest {
    @Test
    fun `a prompt retains its start through attention and completion gets a new origin`() =
        runTest {
            val runtime = runtime()
            val beforeStart = TimeSource.Monotonic.markNow()
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            val start = runtime.snapshot.value.turnStatusSince
            assertNotNull(start)
            assertTrue(start!! >= beforeStart)
            runtime.permissionRequested()
            runtime.onEvent(AppSessionEvent.ToolPermissionResolved("call-1"))
            assertEquals(start, runtime.snapshot.value.turnStatusSince)

            val beforeCompletion = TimeSource.Monotonic.markNow()
            runtime.onEvent(AppSessionEvent.TurnComplete("end_turn"), closesPrompt = true)
            val finished = runtime.snapshot.value.turnStatusSince
            assertNotNull(finished)
            assertTrue(finished!! >= beforeCompletion)
            runtime.beginAttach()
            runtime.settleAttach(turnRunning = false)
            assertNull(runtime.snapshot.value.turnStatusSince)
        }

    @Test
    fun `an attach that finds the turn running reopens it into the same reply`() =
        runTest {
            val runtime = runtime()
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runtime.onEvent(AppSessionEvent.AgentMessage(contentBlock = ContentBlock.Text("partial")))
            runtime.onEvent(AppSessionEvent.TurnComplete(AppSessionEvent.STOP_REASON_DROPPED), closesPrompt = true)

            runtime.beginAttach()
            runtime.settleAttach(turnRunning = true)

            val reopened = runtime.snapshot.value
            assertTrue(reopened.isStreaming)
            assertEquals(TurnStatus.WORKING, reopened.turnStatus)
            assertTrue(reopened.messages.last().isStreaming)
            runtime.onEvent(AppSessionEvent.AgentMessage(contentBlock = ContentBlock.Text(" more")))
            val replies =
                runtime.snapshot.value.messages
                    .dropWhile { it.role == ChatMessage.Role.USER }
            assertEquals(listOf("partial more"), replies.map { it.content })
        }

    private fun runtime() = SessionRuntime(sessionId = "ses_status")

    private suspend fun SessionRuntime.permissionRequested(toolCallId: String = "call-1") =
        onEvent(
            AppSessionEvent.ToolPermissionRequested(
                toolCallId = toolCallId,
                requestId = toolCallId,
                title = "Run command?",
                options = emptyList(),
            ),
        )

    private suspend fun SessionRuntime.elicitationRequested() =
        onEvent(
            AppSessionEvent.ElicitationRequested(
                ChatElicitationRequest.Form(
                    key = "elicit-1",
                    message = "Pick one",
                    sessionId = "ses_status",
                ),
            ),
        )

    private fun SessionRuntime.status(): TurnStatus = snapshot.value.turnStatus

    @Test
    fun `a new prompt is working`() =
        runTest {
            val runtime = runtime()
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())

            assertEquals(TurnStatus.WORKING, runtime.status())
        }

    @Test
    fun `a pending permission is attention and resolution returns to working`() =
        runTest {
            val runtime = runtime()
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())

            runtime.permissionRequested()
            assertEquals(TurnStatus.NEEDS_ATTENTION, runtime.status())

            runtime.onEvent(AppSessionEvent.ToolPermissionResolved("call-1"))
            assertEquals(TurnStatus.WORKING, runtime.status())
        }

    @Test
    fun `a pending elicitation is attention and resolution returns to working`() =
        runTest {
            val runtime = runtime()
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())

            runtime.elicitationRequested()
            assertEquals(TurnStatus.NEEDS_ATTENTION, runtime.status())

            runtime.onEvent(AppSessionEvent.ElicitationResolved("elicit-1"))
            assertEquals(TurnStatus.WORKING, runtime.status())
        }

    @Test
    fun `a completed url elicitation stops needing attention`() =
        runTest {
            val runtime = runtime()
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runtime.onEvent(
                AppSessionEvent.ElicitationRequested(
                    ChatElicitationRequest.Url(
                        key = "url-1",
                        message = "Open the link",
                        sessionId = "ses_status",
                        elicitationId = "el-1",
                        url = "https://example.test/auth",
                    ),
                ),
            )
            assertEquals(TurnStatus.NEEDS_ATTENTION, runtime.status())

            runtime.onEvent(AppSessionEvent.ElicitationCompleted("el-1"))
            assertEquals(TurnStatus.WORKING, runtime.status())
        }

    @Test
    fun `a successful turn is finished until the next prompt`() =
        runTest {
            val runtime = runtime()
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runtime.onEvent(AppSessionEvent.AgentMessage(contentBlock = ContentBlock.Text("done")))
            runtime.onEvent(AppSessionEvent.TurnComplete("end_turn"), closesPrompt = true)

            assertEquals(TurnStatus.FINISHED, runtime.status())
            runtime.onEvent(AppSessionEvent.SessionInfoUpdated(title = "later", updatedAt = null))
            assertEquals(TurnStatus.FINISHED, runtime.status())

            runtime.onLocalPromptStarted("again", emptyList(), emptyList())
            assertEquals(TurnStatus.WORKING, runtime.status())
        }

    @Test
    fun `a cancelled turn is unknown, never finished`() =
        runTest {
            val runtime = runtime()
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runtime.onEvent(AppSessionEvent.TurnComplete("cancelled"), closesPrompt = true)
            assertEquals(TurnStatus.UNKNOWN, runtime.status())
        }

    @Test
    fun `refusal and turn limits are errors`() =
        runTest {
            val runtime = runtime()
            for (stopReason in listOf("refusal", "max_tokens", "max_turn_requests")) {
                runtime.onLocalPromptStarted("go", emptyList(), emptyList())
                runtime.onEvent(AppSessionEvent.TurnComplete(stopReason), closesPrompt = true)
                assertEquals("stop reason $stopReason", TurnStatus.ERROR, runtime.status())
            }
        }

    @Test
    fun `an unrecognized or missing stop reason stays unknown`() =
        runTest {
            val runtime = runtime()
            for (stopReason in listOf("something-new", "unknown")) {
                runtime.onLocalPromptStarted("go", emptyList(), emptyList())
                runtime.onEvent(AppSessionEvent.TurnComplete(stopReason), closesPrompt = true)
                assertEquals("stop reason $stopReason", TurnStatus.UNKNOWN, runtime.status())
            }
        }

    @Test
    fun `a failed prompt send is an error until the next turn`() =
        runTest {
            val runtime = runtime()
            runtime.onLocalPromptStarted("go", emptyList(), emptyList(), clientId = "c-1")
            runtime.onPromptSendFailed("c-1")

            assertEquals(TurnStatus.ERROR, runtime.status())
            // The queue shows the unsent prompt FAILED; the transcript must not also show it as sent.
            assertTrue(
                runtime.snapshot.value.messages
                    .none { it.role == ChatMessage.Role.USER },
            )
            runtime.onLocalPromptStarted("retry", emptyList(), emptyList())
            assertEquals(TurnStatus.WORKING, runtime.status())
        }

    @Test
    fun `a turn that ends drops a request it can no longer wait on`() =
        runTest {
            val runtime = runtime()
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runtime.permissionRequested()
            assertEquals(TurnStatus.NEEDS_ATTENTION, runtime.status())

            runtime.onEvent(AppSessionEvent.TurnComplete("end_turn"), closesPrompt = true)
            assertEquals(TurnStatus.FINISHED, runtime.status())
        }

    @Test
    fun `prompt rollback preserves an acknowledged cancellation and clears attention`() =
        runTest {
            val runtime = runtime()
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runtime.elicitationRequested()
            runtime.onLocalCancel()
            runtime.onPromptSendFailed(null)
            assertEquals(TurnStatus.UNKNOWN, runtime.status())

            runtime.onLocalPromptStarted("retry", emptyList(), emptyList())
            runtime.onEvent(AppSessionEvent.TurnComplete("cancelled"), closesPrompt = true)
            runtime.onPromptSendFailed(null)
            assertEquals(TurnStatus.UNKNOWN, runtime.status())

            runtime.onLocalPromptStarted("retry", emptyList(), emptyList())
            runtime.onEvent(AppSessionEvent.TurnComplete("error"), closesPrompt = true)
            runtime.onPromptSendFailed(null)
            assertEquals(TurnStatus.ERROR, runtime.status())
        }

    @Test
    fun `reattachment forgets a retained outcome but keeps one reported during the attach`() =
        runTest {
            val runtime = runtime()
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runtime.onEvent(AppSessionEvent.TurnComplete("end_turn"), closesPrompt = true)
            runtime.beginAttach()
            runtime.settleAttach(turnRunning = false)
            assertEquals(TurnStatus.UNKNOWN, runtime.status())

            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runtime.onEvent(AppSessionEvent.TurnComplete("refusal"), closesPrompt = true)
            runtime.beginAttach()
            runtime.settleAttach(turnRunning = false)
            assertEquals(TurnStatus.UNKNOWN, runtime.status())

            // `_ferngeist/turn_result` lands mid-attach, before the attach closes.
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            // A reattach follows a transport reset, which ends the prompt's stream first.
            runtime.onEvent(AppSessionEvent.TurnComplete(AppSessionEvent.STOP_REASON_DROPPED), closesPrompt = true)
            runtime.beginAttach()
            runtime.onEvent(AppSessionEvent.TurnComplete("refusal"))
            assertEquals("held until the attach settles", TurnStatus.UNKNOWN, runtime.status())
            runtime.settleAttach(turnRunning = false)
            assertEquals(TurnStatus.ERROR, runtime.status())
        }

    @Test
    fun `hydration and load never manufacture a finished outcome`() =
        runTest {
            val runtime = runtime()
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runtime.onEvent(AppSessionEvent.TurnComplete("end_turn"), closesPrompt = true)
            assertEquals(TurnStatus.FINISHED, runtime.status())

            runtime.beginHydration()
            assertEquals(TurnStatus.UNKNOWN, runtime.status())
            runtime.completeHydration()
            assertEquals(TurnStatus.UNKNOWN, runtime.status())

            runtime.onEvent(AppSessionEvent.TurnEndUnheard)
            assertEquals(TurnStatus.UNKNOWN, runtime.status())

            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runtime.onEvent(AppSessionEvent.TurnComplete("end_turn"), closesPrompt = true)
            runtime.failHydration("boom")
            assertEquals(TurnStatus.UNKNOWN, runtime.status())
        }
}
