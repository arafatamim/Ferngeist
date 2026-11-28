package com.tamimarafat.ferngeist.acp.bridge.session

import com.agentclientprotocol.model.ContentBlock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionCancelledTurnTest {
    @Test
    fun cancelled_terminal_event_marks_the_stopped_reply() =
        runTest {
            val runtime = SessionRuntime(sessionId = "ses_test")
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runtime.onEvent(AppSessionEvent.AgentMessage(contentBlock = ContentBlock.Text("partial")))
            runtime.onLocalCancel()
            runtime.onEvent(AppSessionEvent.TurnComplete("cancelled"), closesPrompt = true)

            val reply =
                runtime.snapshot.value.messages
                    .last()
            assertEquals(true, reply.turn?.cancelled)
        }

    @Test
    fun cancelled_terminal_event_marks_a_late_tail_after_stop() =
        runTest {
            val runtime = SessionRuntime(sessionId = "ses_test")
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runtime.onEvent(AppSessionEvent.AgentMessage(contentBlock = ContentBlock.Text("partial")))
            runtime.onLocalCancel()
            runtime.onEvent(AppSessionEvent.AgentMessage(contentBlock = ContentBlock.Text("late")))
            runtime.onEvent(AppSessionEvent.TurnComplete("cancelled"), closesPrompt = true)

            val reply =
                runtime.snapshot.value.messages
                    .last()
            assertEquals(true, reply.turn?.cancelled)
        }

    @Test
    fun dropped_stream_ends_the_turn_without_marking_or_timing_the_reply() =
        runTest {
            val runtime = SessionRuntime(sessionId = "ses_test")
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runtime.onEvent(AppSessionEvent.AgentMessage(contentBlock = ContentBlock.Text("partial")))
            runtime.onEvent(AppSessionEvent.TurnComplete(AppSessionEvent.STOP_REASON_DROPPED), closesPrompt = true)

            val snapshot = runtime.snapshot.value
            val reply = snapshot.messages.last()
            assertEquals(false, snapshot.isStreaming)
            assertEquals(false, reply.cancelled)
            assertNull("the agent may still be running it, so no end time is known", reply.turn)
        }

    @Test
    fun droppedStream_failedReattach_leavesTurnResolved() =
        runTest {
            val runtime = SessionRuntime(sessionId = "ses_test")
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runtime.onEvent(AppSessionEvent.TurnComplete(AppSessionEvent.STOP_REASON_DROPPED), closesPrompt = true)
            assertEquals(true, runtime.snapshot.value.turnUnresolved)

            runtime.beginAttach()
            // What a failed attach settles with (SessionGateway.attachLocked's finally).
            runtime.settleAttach(turnRunning = true)

            assertEquals(
                "a reconnect that never lands must not keep the turn live",
                false,
                runtime.snapshot.value.turnUnresolved,
            )
        }
}
