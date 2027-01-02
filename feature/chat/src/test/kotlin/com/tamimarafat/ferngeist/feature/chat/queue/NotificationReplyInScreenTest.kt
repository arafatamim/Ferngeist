package com.tamimarafat.ferngeist.feature.chat.queue

import com.tamimarafat.ferngeist.core.model.ChatConnectionState
import com.tamimarafat.ferngeist.core.model.MessageDeliveryStatus
import com.tamimarafat.ferngeist.core.model.QueuedPromptRecord
import com.tamimarafat.ferngeist.feature.chat.ChatIntent
import com.tamimarafat.ferngeist.feature.chat.ChatViewModel
import com.tamimarafat.ferngeist.feature.chat.ChatViewModelTestBase
import com.tamimarafat.ferngeist.feature.chat.InMemoryPendingPromptStore
import com.tamimarafat.ferngeist.feature.chat.TestFacade
import com.tamimarafat.ferngeist.feature.chat.TestFacadeFactory
import com.tamimarafat.ferngeist.feature.chat.readySnapshot
import com.tamimarafat.ferngeist.feature.chat.testStores
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

private const val SERVER = "server_1"
private const val SESSION = "session_1"

/** A chat screen and the notification reply sender sharing one chat's queue. */
@OptIn(ExperimentalCoroutinesApi::class)
class NotificationReplyInScreenTest : ChatViewModelTestBase() {
    private val store = InMemoryPendingPromptStore()
    private val arbiter = ChatPromptArbiter(store)
    private val reply = QueuedPromptRecord(clientId = "reply-1", text = "ship it")
    private val facade =
        object : TestFacade(sendResult = true) {
            init {
                connectionStateFlow.value = ChatConnectionState.Connected
            }
        }

    @Test
    fun `a waiting reply deleted in the screen is gone for its sender too`() =
        runTest {
            arbiter.hold(SERVER, SESSION, reply)
            val screen = openMidTurn()

            screen.dispatch(ChatIntent.RemoveQueuedMessage(reply.clientId))
            advanceUntilIdle()

            assertFalse(arbiter.claim(SERVER, SESSION, reply))
            assertEquals(emptyList<String>(), storedTexts())
        }

    @Test
    fun `a waiting reply force-sent in the screen goes out once`() =
        runTest {
            arbiter.hold(SERVER, SESSION, reply)
            val screen = openMidTurn()

            screen.dispatch(ChatIntent.ForceSendMessage(reply.clientId))
            facade.emitSnapshot(readySnapshot(isStreaming = false))
            advanceUntilIdle()

            assertEquals(listOf(reply.clientId), facade.sentClientIds)
            assertFalse(arbiter.claim(SERVER, SESSION, reply))
            assertEquals(emptyList<String>(), storedTexts())
        }

    @Test
    fun `a message joined onto a waiting reply leaves the sender nothing to send`() =
        runTest {
            arbiter.hold(SERVER, SESSION, reply)
            val screen = openMidTurn()

            screen.dispatch(ChatIntent.SendMessage("then tag it"))
            advanceUntilIdle()

            assertFalse(arbiter.claim(SERVER, SESSION, reply))
            assertEquals(listOf("ship it\nthen tag it"), storedTexts())
        }

    @Test
    fun `a reply its sender already dispatched takes no further text from the screen`() =
        runTest {
            arbiter.hold(SERVER, SESSION, reply)
            arbiter.claim(SERVER, SESSION, reply)
            val screen = openMidTurn()

            screen.dispatch(ChatIntent.SendMessage("then tag it"))
            screen.dispatch(ChatIntent.RemoveQueuedMessage(reply.clientId))
            advanceUntilIdle()

            val bubbles = screen.state.value.pendingMessages
            assertEquals(listOf(MessageDeliveryStatus.SENDING, MessageDeliveryStatus.QUEUED), bubbles.map { it.status })
            assertEquals(listOf("ship it", "then tag it"), storedTexts())
        }

    @Test
    fun `a screen that opened before the reply does not erase it`() =
        runTest {
            val screen = openMidTurn()
            arbiter.hold(SERVER, SESSION, reply)

            screen.dispatch(ChatIntent.SendMessage("mine"))
            advanceUntilIdle()

            assertEquals(setOf("mine", "ship it"), storedTexts().toSet())
        }

    @Test
    fun `the screen's queued prompt waits while a reply is being sent`() =
        runTest {
            val screen = openMidTurn()
            screen.dispatch(ChatIntent.SendMessage("mine"))
            advanceUntilIdle()
            val replyTurn = CompletableDeferred<Unit>()
            launch { arbiter.inSendLane(SERVER, SESSION) { replyTurn.await() } }
            advanceUntilIdle()

            // The running turn ends, which wakes the screen and the sender alike.
            facade.emitSnapshot(readySnapshot(isStreaming = false))
            advanceUntilIdle()
            assertEquals(emptyList<String>(), facade.sentClientIds)

            // The sender lets go while a turn still runs: the screen goes back to waiting for it.
            facade.emitSnapshot(readySnapshot(isStreaming = true))
            replyTurn.complete(Unit)
            advanceUntilIdle()
            assertEquals(emptyList<String>(), facade.sentClientIds)

            facade.emitSnapshot(readySnapshot(isStreaming = false))
            advanceUntilIdle()
            assertEquals(1, facade.sentClientIds.size)
        }

    private suspend fun storedTexts() = store.restore(SERVER, SESSION).map { it.text }

    private suspend fun TestScope.openMidTurn(): ChatViewModel {
        val screen =
            createViewModel(
                facadeFactory = TestFacadeFactory { facade },
                stores = testStores(promptArbiter = arbiter),
            )
        advanceUntilIdle()
        facade.emitSnapshot(readySnapshot(isStreaming = true))
        advanceUntilIdle()
        return screen
    }
}
