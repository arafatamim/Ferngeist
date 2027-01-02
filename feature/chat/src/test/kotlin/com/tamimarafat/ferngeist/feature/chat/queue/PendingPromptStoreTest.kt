package com.tamimarafat.ferngeist.feature.chat.queue

import android.app.Application
import com.tamimarafat.ferngeist.core.model.QueuedPromptRecord
import com.tamimarafat.ferngeist.core.model.store.TargetDataAccess
import com.tamimarafat.ferngeist.core.model.store.TargetDataLock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PendingPromptStoreTest {
    private val store =
        DataStorePendingPromptStore(
            context = RuntimeEnvironment.getApplication(),
            json = Json { ignoreUnknownKeys = true },
            ioDispatcher = UnconfinedTestDispatcher(),
            targetData = TargetDataAccess(TargetDataLock(), { true }, { true }),
        )

    @Test
    fun `a prompt joins, changes in place and leaves the queue without touching the others`() =
        runBlocking {
            val typed = QueuedPromptRecord("typed", "typed in the chat")
            val reply = QueuedPromptRecord("reply", "typed on the card")
            val later = QueuedPromptRecord("later", "another reply")
            store.save("srv", "a", listOf(typed))

            store.put("srv", "a", reply)
            store.put("srv", "a", later)
            store.put("srv", "a", reply.copy(dispatched = true))
            assertEquals(listOf(typed, reply.copy(dispatched = true), later), store.restore("srv", "a"))

            store.remove("srv", "a", "reply")
            assertEquals(listOf(typed, later), store.restore("srv", "a"))
            assertEquals(emptyList<QueuedPromptRecord>(), store.restore("srv", "b"))
        }
}
