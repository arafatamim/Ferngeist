package com.tamimarafat.ferngeist.acp.bridge.session.persist

import com.tamimarafat.ferngeist.acp.bridge.session.SessionLoadState
import com.tamimarafat.ferngeist.acp.bridge.session.SessionSnapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.OutputStream
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class SessionStateStoreTest {
    private val dir = Files.createTempDirectory("chat-state").toFile()

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun TestScope.store(
        maxChats: Int = 32,
        maxBytes: Long = 8L * 1024 * 1024,
    ) = SessionStateStore(dir, maxChats, maxBytes, ioDispatcher = UnconfinedTestDispatcher(testScheduler))

    private fun text(state: String): (OutputStream) -> Unit = { it.write(state.encodeToByteArray()) }

    private fun TestScope.save(
        store: SessionStateStore,
        chatId: String,
        state: String,
    ) {
        val ready = MutableStateFlow(SessionSnapshot(chatId, loadState = SessionLoadState.READY))
        val saving = backgroundScope.launch { store.keepSaved(chatId, ready, MutableStateFlow(true)) { text(state) } }
        runCurrent()
        saving.cancel()
    }

    @Test
    fun `a saved state reads back after process death and is gone once deleted`() =
        runTest {
            save(store(), "srv/s1", """{"x":1}""")

            val reopened = store()
            assertEquals("""{"x":1}""", reopened.read("srv/s1"))
            reopened.delete("srv/s1")
            assertNull(reopened.read("srv/s1"))
        }

    @Test
    fun `storage keeps only the most recently saved chats`() =
        runTest {
            val store = store(maxChats = 2)
            listOf("a", "b", "c").forEach { id ->
                save(store, "srv/$id", id)
                // File times resolve to the second on some filesystems; keep the order unambiguous.
                dir.listFiles()!!.forEach { if (it.name.contains("srv%2F$id")) it.setLastModified(id[0].code * 1_000L) }
            }

            assertNull("the oldest chat is pruned", store.read("srv/a"))
            assertEquals("c", store.read("srv/c"))
        }

    @Test
    fun `a state past the byte budget is not saved and drops the chat's older state`() =
        runTest {
            val store = store(maxBytes = 4)
            save(store, "srv/s1", "1234")
            assertEquals("1234", store.read("srv/s1"))

            save(store, "srv/s1", "12345")

            assertNull(store.read("srv/s1"))
            assertEquals("no partial file stays behind", emptyList<String>(), dir.list()!!.toList())
        }

    @Test
    fun `a streaming chat is saved only when its turn ends or the app backgrounds`() =
        runTest {
            val snapshot =
                MutableStateFlow(SessionSnapshot("s1", loadState = SessionLoadState.READY, isStreaming = true))
            val foreground = MutableStateFlow(true)
            var saves = 0
            backgroundScope.launch { store().keepSaved("srv/s1", snapshot, foreground) { text("${++saves}") } }
            runCurrent()

            snapshot.value = snapshot.value.copy(title = "chunk")
            runCurrent()
            assertEquals("no save while the turn streams", 0, saves)

            foreground.value = false
            runCurrent()
            assertEquals("backgrounding saves mid-turn", 1, saves)

            snapshot.value = snapshot.value.copy(isStreaming = false)
            runCurrent()
            assertEquals("the turn end saves", 2, saves)
        }
}
