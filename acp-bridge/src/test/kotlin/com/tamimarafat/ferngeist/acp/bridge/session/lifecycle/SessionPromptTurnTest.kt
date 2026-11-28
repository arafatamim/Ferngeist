package com.tamimarafat.ferngeist.acp.bridge.session.lifecycle

import com.agentclientprotocol.model.ContentBlock
import com.tamimarafat.ferngeist.acp.bridge.session.AppSessionEvent
import com.tamimarafat.ferngeist.acp.bridge.session.SessionRuntime
import com.tamimarafat.ferngeist.core.model.TurnStatus
import com.tamimarafat.ferngeist.core.model.content
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A turn lasts until the agent answers this client's prompt (ACP), whatever else ends it early. */
class SessionPromptTurnTest {
    @Test
    fun a_stop_keeps_the_turn_running_until_the_agent_answers_it() =
        runTest {
            val runtime = SessionRuntime(sessionId = "ses_test")
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runtime.onLocalCancel()
            // The SDK refuses another prompt until this one is answered.
            assertTrue(runtime.snapshot.value.isStreaming)

            runtime.onEvent(AppSessionEvent.TurnComplete("cancelled"), closesPrompt = true)
            assertFalse(runtime.snapshot.value.isStreaming)
        }

    @Test
    fun a_turn_end_other_than_the_open_prompts_reply_leaves_its_turn_running() =
        runTest {
            val runtime = SessionRuntime(sessionId = "ses_test")
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runtime.onEvent(AppSessionEvent.AgentMessage(contentBlock = ContentBlock.Text("working")))

            // A gateway's turn_ended for an earlier connection's prompt, or an unheard close.
            runtime.onEvent(AppSessionEvent.TurnComplete("end_turn"))
            runtime.onEvent(AppSessionEvent.TurnEndUnheard)

            val snapshot = runtime.snapshot.value
            assertTrue(snapshot.isStreaming)
            assertTrue(snapshot.messages.last().isStreaming)
            assertEquals(TurnStatus.WORKING, snapshot.turnStatus)
        }

    @Test
    fun output_after_the_agent_answered_the_prompt_lands_closed() =
        runTest {
            val runtime = SessionRuntime(sessionId = "ses_test")
            runtime.onLocalPromptStarted("go", emptyList(), emptyList())
            runtime.onEvent(AppSessionEvent.AgentMessage(contentBlock = ContentBlock.Text("Done.")))
            runtime.onEvent(AppSessionEvent.TurnComplete("end_turn"), closesPrompt = true)

            // Hermes runs a queued prompt after replying; no turn end will ever close it.
            runtime.onEvent(AppSessionEvent.AgentMessage(contentBlock = ContentBlock.Text(" Queued work")))

            val snapshot = runtime.snapshot.value
            assertFalse(snapshot.isStreaming)
            assertTrue(snapshot.messages.none { it.isStreaming })
            assertTrue(snapshot.messages.any { it.content.contains("Queued work") })
        }
}
