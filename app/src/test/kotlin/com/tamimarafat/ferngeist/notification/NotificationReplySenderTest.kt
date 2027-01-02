package com.tamimarafat.ferngeist.notification

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.os.Parcelable
import androidx.core.app.NotificationCompat
import com.tamimarafat.ferngeist.R
import com.tamimarafat.ferngeist.core.model.ChatConnectionState
import com.tamimarafat.ferngeist.core.model.ChatLoadState
import com.tamimarafat.ferngeist.core.model.ChatSessionFacade
import com.tamimarafat.ferngeist.core.model.ChatSessionFacadeFactory
import com.tamimarafat.ferngeist.core.model.ChatSessionSnapshot
import com.tamimarafat.ferngeist.core.model.QueuedPromptRecord
import com.tamimarafat.ferngeist.feature.chat.queue.ChatPromptArbiter
import com.tamimarafat.ferngeist.feature.chat.queue.PendingPromptStore
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class NotificationReplySenderTest {
    private val context = RuntimeEnvironment.getApplication()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val dispatcher = StandardTestDispatcher()
    private val target = ChatDeepLinkTarget("srv", "s1", "/work", "Fix login", null)
    private val store = FakePromptStore()
    private val agent = FakeAgent()
    private val arbiter = ChatPromptArbiter(store)
    private val sender by lazy { NotificationReplySender(agent, arbiter, ReplyCards(context)) }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        ensureNotificationChannels(context)
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun reply(text: String) = NotificationReply(target, CARD_TAG, text)

    private fun failureCards(): List<Notification> =
        manager.activeNotifications.filter { it.tag != CARD_TAG }.map { it.notification }

    private fun Notification.text(key: String) = extras.getCharSequence(key)?.toString()

    @Test
    fun `a delivered reply shows on its card and leaves nothing behind`() =
        runTest(dispatcher) {
            val card = NotificationCompat.Builder(context, ALERTS_CHANNEL_ID).setSmallIcon(R.drawable.ic_notification)
            manager.notify(CARD_TAG, CHAT_CARD_ID, card.build())

            sender.send(reply("ship it"))
            assertTrue("the service must stay up", sender.busy.value)
            advanceUntilIdle()

            assertEquals(listOf("ship it"), agent.received)
            assertEquals(emptyList<QueuedPromptRecord>(), store.records)
            assertFalse(sender.busy.value)
            val items =
                manager.activeNotifications
                    .single()
                    .notification.extras
                    .getParcelableArray("android.remoteInputHistoryItems", Parcelable::class.java)
            val item = checkNotNull(items).single()
            val getText = item.javaClass.getMethod("getText")
            assertEquals("ship it", getText.invoke(item)?.toString())
        }

    @Test
    fun `a reply whose chat does not open stays queued and alerts with the text`() =
        runTest(dispatcher) {
            agent.loadFailure = "agent exited"

            sender.send(reply("ship it"))
            advanceUntilIdle()

            assertEquals(emptyList<String>(), agent.received)
            assertEquals(listOf("ship it" to false), store.records.map { it.text to it.dispatched })
            val alert = failureCards().single()
            assertEquals(context.getString(R.string.notification_reply_not_sent), alert.text(Notification.EXTRA_TITLE))
            assertEquals("ship it", alert.text(Notification.EXTRA_BIG_TEXT))
            assertEquals("opening the chat must clear it", "srv/s1", alert.extras.getString(CHAT_ID_EXTRA))
            assertFalse(sender.busy.value)
        }

    @Test
    fun `a chat that never connects gives up instead of holding the service`() =
        runTest(dispatcher) {
            agent.connection.value = ChatConnectionState.Connecting

            sender.send(reply("ship it"))
            advanceUntilIdle()

            assertFalse(sender.busy.value)
            assertEquals(1, failureCards().size)
            assertEquals(1, store.records.size)
        }

    @Test
    fun `a reply cut off mid-turn stays marked as possibly delivered`() =
        runTest(dispatcher) {
            agent.onPrompt = { false }

            sender.send(reply("ship it"))
            advanceUntilIdle()

            assertEquals(listOf("ship it" to true), store.records.map { it.text to it.dispatched })
            val title = failureCards().single().text(Notification.EXTRA_TITLE)
            assertEquals(context.getString(R.string.notification_reply_unconfirmed), title)
        }

    @Test
    fun `a reply waits for the running turn however long it takes`() =
        runTest(dispatcher) {
            agent.snapshot.value = snapshot(running = true)

            sender.send(reply("ship it"))
            advanceUntilIdle()
            assertEquals(emptyList<String>(), agent.received)
            assertTrue(sender.busy.value)

            agent.snapshot.value = snapshot(running = false)
            advanceUntilIdle()
            assertEquals(listOf("ship it"), agent.received)
        }

    @Test
    fun `a waiting reply deleted in the chat's screen is not sent, restored or reported`() =
        runTest(dispatcher) {
            replyTakenByScreen { emptyList() }

            assertEquals(emptyList<String>(), agent.received)
            assertEquals(emptyList<QueuedPromptRecord>(), store.records)
            assertEquals(emptyList<Notification>(), failureCards())
            assertFalse(sender.busy.value)
        }

    @Test
    fun `a waiting reply joined into the screen's prompt is left to the screen`() =
        runTest(dispatcher) {
            replyTakenByScreen { reply -> listOf(reply.copy(text = "ship it\nthen tag it")) }

            assertEquals(emptyList<String>(), agent.received)
            assertEquals(listOf("ship it\nthen tag it" to false), store.records.map { it.text to it.dispatched })
            assertEquals(emptyList<Notification>(), failureCards())
        }

    /** Replies mid-turn, has a screen restore the chat and store what [edit] makes of the reply, then ends the turn. */
    private suspend fun TestScope.replyTakenByScreen(edit: (QueuedPromptRecord) -> List<QueuedPromptRecord>) {
        agent.snapshot.value = snapshot(running = true)
        sender.send(reply("ship it"))
        runCurrent()
        arbiter.save("srv", "s1", edit(arbiter.restore("srv", "s1").single()))
        agent.snapshot.value = snapshot(running = false)
        advanceUntilIdle()
    }

    @Test
    fun `a reply waits while the chat's screen sends its own prompt at the turn's end`() =
        runTest(dispatcher) {
            agent.snapshot.value = snapshot(running = true)
            sender.send(reply("ship it"))
            runCurrent()
            val screenSend = CompletableDeferred<Unit>()
            launch { arbiter.inSendLane("srv", "s1") { screenSend.await() } }
            runCurrent()

            agent.snapshot.value = snapshot(running = false)
            advanceUntilIdle()
            assertEquals(emptyList<String>(), agent.received)

            // The screen closes mid-turn, which frees the chat while its turn runs on.
            agent.snapshot.value = snapshot(running = true)
            screenSend.complete(Unit)
            advanceUntilIdle()
            assertEquals(emptyList<String>(), agent.received)

            agent.snapshot.value = snapshot(running = false)
            advanceUntilIdle()
            assertEquals(listOf("ship it"), agent.received)
        }

    @Test
    fun `a reply that cannot be stored alerts with the text`() =
        runTest(dispatcher) {
            store.failure = IOException("disk full")

            sender.send(reply("ship it"))
            advanceUntilIdle()

            assertEquals("ship it", failureCards().single().text(Notification.EXTRA_BIG_TEXT))
            assertFalse(sender.busy.value)
        }

    @Test
    fun `a chat load that throws alerts with the text`() =
        runTest(dispatcher) {
            agent.snapshot.value = null
            agent.loadException = IOException("unreachable")

            sender.send(reply("ship it"))
            runCurrent()

            assertEquals("ship it", failureCards().single().text(Notification.EXTRA_BIG_TEXT))
            assertEquals(listOf("ship it"), store.records.map { it.text })
            assertFalse(sender.busy.value)
        }

    @Test
    fun `a send that throws is reported as unconfirmed`() =
        runTest(dispatcher) {
            agent.onPrompt = { throw IOException("socket closed") }

            sender.send(reply("ship it"))
            advanceUntilIdle()

            val title = failureCards().single().text(Notification.EXTRA_TITLE)
            assertEquals(context.getString(R.string.notification_reply_unconfirmed), title)
            assertFalse(sender.busy.value)
        }

    @Test
    fun `a second reply to a chat waits for the first one's turn`() =
        runTest(dispatcher) {
            val firstTurn = CompletableDeferred<Boolean>()
            agent.onPrompt = { if (it == "first") firstTurn.await() else true }

            sender.send(reply("first"))
            sender.send(reply("second"))
            advanceUntilIdle()
            assertEquals(listOf("first"), agent.received)
            assertEquals("both survive a crash, in order", listOf("first", "second"), store.records.map { it.text })

            firstTurn.complete(true)
            advanceUntilIdle()
            assertEquals(listOf("first", "second"), agent.received)
            assertEquals(emptyList<QueuedPromptRecord>(), store.records)
            assertFalse(sender.busy.value)
        }

    /** The agent behind every facade the sender opens. */
    private class FakeAgent : ChatSessionFacadeFactory {
        val received = mutableListOf<String>()
        val connection = MutableStateFlow<ChatConnectionState>(ChatConnectionState.Connected)
        val snapshot = MutableStateFlow<ChatSessionSnapshot?>(snapshot(running = false))
        var loadFailure: String? = null
        var loadException: Exception? = null
        var onPrompt: suspend (String) -> Boolean = { true }

        override fun create(
            scope: CoroutineScope,
            serverId: String,
            sessionId: String,
            cwd: String,
        ): ChatSessionFacade {
            val failures = MutableSharedFlow<String>()
            val attached = MutableStateFlow<ChatSessionSnapshot?>(null)
            return mockk(relaxed = true) {
                every { connectionState } returns connection
                every { sessionSnapshot } answers { if (loadFailure == null) snapshot else attached }
                every { loadFailed } returns failures
                every { authentication } returns MutableStateFlow(null)
                coEvery { loadSession() } coAnswers
                    {
                        loadException?.let { error -> throw error }
                        loadFailure?.let { reason -> failures.emit(reason) }
                    }
                coEvery { sendMessage(any(), any(), any(), any(), any()) } coAnswers
                    {
                        received += firstArg<String>()
                        onPrompt(firstArg())
                    }
            }
        }
    }

    private class FakePromptStore : PendingPromptStore {
        var records = emptyList<QueuedPromptRecord>()
        var failure: Exception? = null

        override suspend fun restore(
            serverId: String,
            sessionId: String,
        ) = records

        override suspend fun save(
            serverId: String,
            sessionId: String,
            records: List<QueuedPromptRecord>,
        ) {
            this.records = records
        }

        override suspend fun put(
            serverId: String,
            sessionId: String,
            record: QueuedPromptRecord,
        ) {
            failure?.let { throw it }
            val replaced = records.map { if (it.clientId == record.clientId) record else it }
            records = if (record in replaced) replaced else replaced + record
        }

        override suspend fun remove(
            serverId: String,
            sessionId: String,
            clientId: String,
        ) {
            records = records.filterNot { it.clientId == clientId }
        }

        override suspend fun retainTargets(ids: Set<String>) = Unit
    }

    private companion object {
        const val CARD_TAG = "chat:card"

        fun snapshot(running: Boolean) =
            ChatSessionSnapshot(
                loadState = ChatLoadState.READY,
                messages = emptyList(),
                isStreaming = running,
                configOptions = emptyList(),
                availableCommands = emptyList(),
                commandsAdvertised = false,
                error = null,
                usage = null,
                turnRunning = running,
            )
    }
}
