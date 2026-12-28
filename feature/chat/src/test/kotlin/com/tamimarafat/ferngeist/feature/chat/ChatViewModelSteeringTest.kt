package com.tamimarafat.ferngeist.feature.chat

import com.tamimarafat.ferngeist.core.model.ChatAgentCapabilities
import com.tamimarafat.ferngeist.core.model.ChatConnectionState
import com.tamimarafat.ferngeist.core.model.ChatFileData
import com.tamimarafat.ferngeist.core.model.ChatImageData
import com.tamimarafat.ferngeist.core.model.MessageDeliveryStatus
import com.tamimarafat.ferngeist.core.model.PromptExtras
import com.tamimarafat.ferngeist.core.model.SteerOutcome
import com.tamimarafat.ferngeist.core.model.content
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for sending while a turn runs on an agent that takes steered prompts: a prompt waits for
 * the turn unless the user force-sends it, and a steer is never lost nor sent twice.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelSteeringTest : ChatViewModelTestBase() {
    @Test
    fun `a prompt queued mid-turn on a steering agent waits for the turn to end`() =
        runTest {
            val facade = SteeringFacade { SteerOutcome.INJECTED }
            steeringViewModel(facade)

            assertEquals(emptyList<String>(), facade.steered)
            assertEquals(emptyList<String>(), facade.sent)

            facade.emitSnapshot(readySnapshot(isStreaming = false))
            advanceUntilIdle()
            assertEquals(emptyList<String>(), facade.steered)
            assertEquals(listOf("nudge"), facade.sent)
        }

    @Test
    fun `a force-sent prompt is steered into the running turn without stopping it`() =
        runTest {
            val facade = SteeringFacade { SteerOutcome.INJECTED }
            val viewModel = steeringViewModel(facade)

            forceSendPending(viewModel)
            assertEquals(listOf("nudge"), facade.steered)
            facade.emitSnapshot(readySnapshot(messages = listOf(viewModel.echoOf("nudge")), isStreaming = true))
            advanceUntilIdle()
            facade.emitSnapshot(readySnapshot(isStreaming = false))
            advanceUntilIdle()

            assertEquals(0, facade.cancels)
            assertEquals(emptyList<String>(), facade.sent)
            assertTrue(
                viewModel.state.value.pendingMessages
                    .isEmpty(),
            )
        }

    @Test
    fun `a prompt is steered into a turn this screen's own send still holds open`() =
        runTest {
            // A real send holds until its turn ends; the steer must not wait behind it.
            val facade = SteeringFacade(holdSends = true) { SteerOutcome.INJECTED }
            val viewModel = createViewModel(facadeFactory = TestFacadeFactory { facade })
            advanceUntilIdle()
            facade.connect()
            viewModel.dispatch(ChatIntent.SendMessage("go"))
            advanceUntilIdle()
            facade.emitSessionReady()
            advanceUntilIdle()
            facade.emitSnapshot(readySnapshot(messages = listOf(viewModel.echoOf("go")), isStreaming = true))
            advanceUntilIdle()

            viewModel.dispatch(ChatIntent.SendMessage("nudge"))
            advanceUntilIdle()
            forceSendPending(viewModel)

            assertEquals(listOf("go"), facade.sent)
            assertEquals(listOf("nudge"), facade.steered)
            viewModel.clearForTest()
            advanceUntilIdle()
        }

    @Test
    fun `a steer the agent does not take waits for the turn like any queued prompt`() =
        runTest {
            val facade = SteeringFacade { SteerOutcome.NOT_CONSUMED }
            val viewModel = steeringViewModel(facade)

            forceSendPending(viewModel)
            assertEquals(listOf("nudge"), facade.steered)
            assertEquals(MessageDeliveryStatus.QUEUED, viewModel.pendingStatus())
            assertEquals(emptyList<String>(), facade.sent)

            facade.emitSnapshot(readySnapshot(isStreaming = false))
            advanceUntilIdle()
            assertEquals(listOf("nudge"), facade.sent)
        }

    @Test
    fun `a steer cut off before its answer is left to the user to resend`() =
        runTest {
            val facade = SteeringFacade { SteerOutcome.UNCONFIRMED }
            val viewModel = steeringViewModel(facade)

            forceSendPending(viewModel)
            facade.emitSnapshot(readySnapshot(isStreaming = false))
            advanceUntilIdle()

            assertEquals("the agent may already have it", emptyList<String>(), facade.sent)
            assertEquals(MessageDeliveryStatus.FAILED, viewModel.pendingStatus())
        }

    @Test
    fun `a steer cut off by closing the screen comes back failed instead of being lost or resent`() =
        runTest {
            val store = InMemoryPendingPromptStore()
            val viewModel = steeringViewModel(SteeringFacade { awaitCancellation() }, store)
            forceSendPending(viewModel)
            // A later prompt saves the queue again while the steer is still unanswered.
            viewModel.dispatch(ChatIntent.SendMessage("later"))
            advanceUntilIdle()
            viewModel.clearForTest()
            advanceUntilIdle()

            val reopened = TestFacade(sendResult = true)
            val restored =
                createViewModel(
                    facadeFactory = TestFacadeFactory { reopened },
                    stores = testStores(pendingPromptStore = store),
                )
            advanceUntilIdle()
            reopened.emitSnapshot(readySnapshot(dropsRepeatPrompts = true))
            reopened.emitSessionReady()
            advanceUntilIdle()

            assertEquals(1, reopened.sentClientIds.size)
            val steer =
                restored.state.value.pendingMessages
                    .single { it.content == "nudge" }
            assertEquals(MessageDeliveryStatus.FAILED, steer.status)
            assertTrue(steer.clientId !in reopened.sentClientIds)
        }

    @Test
    fun `a removed prompt is never sent and leaves no durable copy`() =
        runTest {
            val facade = SteeringFacade { SteerOutcome.NOT_CONSUMED }
            val store = InMemoryPendingPromptStore()
            val viewModel = steeringViewModel(facade, store)

            viewModel.dispatch(
                ChatIntent.RemoveQueuedMessage(
                    viewModel.state.value.pendingMessages
                        .single()
                        .clientId!!,
                ),
            )
            advanceUntilIdle()
            facade.emitSnapshot(readySnapshot(isStreaming = false))
            advanceUntilIdle()

            assertTrue(
                viewModel.state.value.pendingMessages
                    .isEmpty(),
            )
            assertEquals(emptyList<String>(), facade.sent)
            assertTrue(store.restore("server_1", "session_1").isEmpty())
        }

    /** A view model mid-turn on a steering-capable agent, with "nudge" queued. */
    private suspend fun TestScope.steeringViewModel(
        facade: SteeringFacade,
        store: InMemoryPendingPromptStore = InMemoryPendingPromptStore(),
    ): ChatViewModel {
        val viewModel =
            createViewModel(
                facadeFactory = TestFacadeFactory { facade },
                stores = testStores(pendingPromptStore = store),
            )
        advanceUntilIdle()
        facade.emitSnapshot(readySnapshot(isStreaming = true))
        advanceUntilIdle()
        viewModel.dispatch(ChatIntent.SendMessage("nudge"))
        facade.emitSessionReady()
        advanceUntilIdle()
        return viewModel
    }

    /** Swipes the only prompt still queued up into the running turn. */
    private fun TestScope.forceSendPending(viewModel: ChatViewModel) {
        val queued =
            viewModel.state.value.pendingMessages
                .single { it.status == MessageDeliveryStatus.QUEUED }
        viewModel.dispatch(ChatIntent.ForceSendMessage(queued.clientId!!))
        advanceUntilIdle()
    }

    private fun ChatViewModel.pendingStatus(): MessageDeliveryStatus =
        state.value.pendingMessages
            .single()
            .status
}

private class SteeringFacade(
    private val holdSends: Boolean = false,
    private val answer: suspend () -> SteerOutcome,
) : TestFacade() {
    val sent = mutableListOf<String>()
    val steered = mutableListOf<String>()
    var cancels = 0

    init {
        agentCapabilitiesFlow.value = ChatAgentCapabilities(supportsSteering = true)
    }

    fun connect() {
        connectionStateFlow.value = ChatConnectionState.Connected
    }

    override suspend fun sendMessage(
        text: String,
        images: List<ChatImageData>,
        files: List<ChatFileData>,
        clientId: String,
        extras: PromptExtras,
    ): Boolean {
        sent += text
        if (holdSends) awaitCancellation()
        return true
    }

    override suspend fun steerMessage(
        text: String,
        images: List<ChatImageData>,
        files: List<ChatFileData>,
        clientId: String,
        extras: PromptExtras,
    ): SteerOutcome {
        steered += text
        return answer()
    }

    override suspend fun cancelStreaming(): Boolean {
        cancels++
        return true
    }
}
