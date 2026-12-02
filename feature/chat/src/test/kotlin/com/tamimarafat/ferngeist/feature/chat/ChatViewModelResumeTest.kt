package com.tamimarafat.ferngeist.feature.chat

import com.tamimarafat.ferngeist.core.model.ChatConnectionState
import com.tamimarafat.ferngeist.core.model.MessageDeliveryStatus
import com.tamimarafat.ferngeist.core.model.QueuedPromptRecord
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A chat reopened over a turn only the gateway, or an unresolved drop, says is running: the
 * composer waits on it and the stop action follows it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelResumeTest : ChatViewModelTestBase() {
    @Test
    fun `a prompt waits while the gateway still runs the turn an idle snapshot shows as over`() =
        runTest {
            val facade = StopFacade(cancelSent = true).apply { connect(ChatConnectionState.Connected) }
            val viewModel = createViewModel(facadeFactory = TestFacadeFactory { facade })
            advanceUntilIdle()
            facade.emitSnapshot(readySnapshot(isStreaming = false, turnRunning = true))
            advanceUntilIdle()

            viewModel.dispatch(ChatIntent.SendMessage("next"))
            advanceUntilIdle()
            assertEquals(emptyList<String>(), facade.sentClientIds)

            facade.emitSnapshot(readySnapshot(isStreaming = false, turnRunning = false))
            advanceUntilIdle()
            assertEquals(1, facade.sentClientIds.size)
        }

    @Test
    fun `a restored dispatched prompt is not settled while the gateway still runs its turn`() =
        runTest {
            val record = QueuedPromptRecord(clientId = "c-1", text = "once", dispatched = true)
            val store = InMemoryPendingPromptStore(mapOf(("server_1" to "session_1") to listOf(record)))
            val reopened = TestFacade(sendResult = true)
            val viewModel =
                createViewModel(
                    facadeFactory = TestFacadeFactory { reopened },
                    stores = testStores(pendingPromptStore = store),
                )
            advanceUntilIdle()
            reopened.emitSnapshot(readySnapshot(dropsRepeatPrompts = true, turnRunning = true))
            advanceUntilIdle()
            reopened.emitSessionReady()
            advanceUntilIdle()

            assertEquals("its turn may still be running it", emptyList<String>(), reopened.sentClientIds)
            assertNotEquals(
                MessageDeliveryStatus.FAILED,
                viewModel.state.value.pendingMessages
                    .single()
                    .status,
            )

            reopened.emitSnapshot(readySnapshot(dropsRepeatPrompts = true, turnRunning = false))
            advanceUntilIdle()
            assertEquals(listOf("c-1"), reopened.sentClientIds)
        }

    @Test
    fun `a failed cold attach settles a cached turn whose outcome was unknown`() =
        runTest {
            val load = CompletableDeferred<Unit>()
            val facade =
                object : TestFacade() {
                    override suspend fun cachedSnapshot() =
                        readySnapshot(turnRunning = true).copy(turnUnresolved = true)

                    override suspend fun loadSessionQuietly() {
                        load.await()
                        emitLoadFailed("Could not attach")
                    }
                }
            val viewModel = createViewModel(facadeFactory = TestFacadeFactory { facade })
            advanceUntilIdle()
            assertTrue(viewModel.state.value.turnRunning)

            load.complete(Unit)
            advanceUntilIdle()

            assertEquals("Could not attach", viewModel.state.value.error)
            assertFalse("the cached turn no longer holds the transcript open", viewModel.state.value.turnRunning)
        }

    @Test
    fun `a stop on a gateway-only turn is spent once sent and clears when the turn ends`() =
        runTest {
            val sent = CompletableDeferred<Unit>()
            val facade = StopFacade(cancelSent = true, sending = sent)
            val viewModel = createViewModel(facadeFactory = TestFacadeFactory { facade })
            advanceUntilIdle()
            facade.emitSnapshot(readySnapshot(isStreaming = false, turnRunning = true))
            advanceUntilIdle()
            assertTrue(viewModel.state.value.canStop)

            viewModel.dispatch(ChatIntent.CancelStreaming)
            viewModel.dispatch(ChatIntent.CancelStreaming)
            advanceUntilIdle()
            assertEquals("only one cancel can be in flight", 1, facade.cancels)

            sent.complete(Unit)
            advanceUntilIdle()
            viewModel.dispatch(ChatIntent.CancelStreaming)
            advanceUntilIdle()
            assertEquals("the same turn is already stopping", 1, facade.cancels)
            assertFalse(viewModel.state.value.canStop)

            facade.emitSnapshot(readySnapshot(isStreaming = false, turnRunning = false))
            advanceUntilIdle()
            assertFalse(viewModel.state.value.stopRequested)
        }

    @Test
    fun `an unresolved turn offers stop only while its session can carry it`() =
        runTest {
            val facade = StopFacade(cancelSent = true).apply { connect(ChatConnectionState.Connected) }
            val viewModel = createViewModel(facadeFactory = TestFacadeFactory { facade })
            advanceUntilIdle()
            facade.emitSnapshot(readySnapshot(isStreaming = false, turnRunning = true))
            facade.emitSessionReady()
            advanceUntilIdle()
            assertTrue(viewModel.state.value.canStop)

            facade.connect(ChatConnectionState.Disconnected)
            advanceUntilIdle()
            assertTrue("the agent may still run it", viewModel.state.value.turnRunning)
            assertFalse("a stop cannot reach the agent offline", viewModel.state.value.canStop)

            facade.connect(ChatConnectionState.Connected)
            facade.emitSessionReady()
            advanceUntilIdle()
            assertTrue(viewModel.state.value.canStop)
        }

    @Test
    fun `a stop that never reached the agent keeps the turn stoppable`() =
        runTest {
            val facade = StopFacade(cancelSent = false)
            val viewModel = createViewModel(facadeFactory = TestFacadeFactory { facade })
            advanceUntilIdle()
            facade.emitSnapshot(readySnapshot(isStreaming = false, turnRunning = true))
            advanceUntilIdle()

            viewModel.dispatch(ChatIntent.CancelStreaming)
            advanceUntilIdle()

            assertEquals(1, facade.cancels)
            assertTrue("nothing reached the agent, so the user can stop again", viewModel.state.value.canStop)

            viewModel.dispatch(ChatIntent.CancelStreaming)
            advanceUntilIdle()
            assertEquals(2, facade.cancels)
        }

    @Test
    fun `losing the connection keeps a streaming turn streaming`() =
        runTest {
            val facade = StopFacade(cancelSent = true).apply { connect(ChatConnectionState.Connected) }
            val viewModel = createViewModel(facadeFactory = TestFacadeFactory { facade })
            advanceUntilIdle()
            facade.emitSnapshot(readySnapshot(isStreaming = true))
            advanceUntilIdle()

            facade.connect(ChatConnectionState.Disconnected)
            advanceUntilIdle()

            assertTrue("only the session says when its turn ends", viewModel.state.value.isStreaming)
        }
}

/** Records stops, which reach the agent only when [cancelSent]. */
private class StopFacade(
    private val cancelSent: Boolean,
    private val sending: CompletableDeferred<Unit>? = null,
) : TestFacade() {
    var cancels = 0

    fun connect(state: ChatConnectionState) {
        connectionStateFlow.value = state
    }

    override suspend fun cancelStreaming(): Boolean {
        cancels++
        sending?.await()
        return cancelSent
    }
}
