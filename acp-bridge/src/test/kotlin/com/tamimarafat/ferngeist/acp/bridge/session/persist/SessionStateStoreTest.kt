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
import java.io.File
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
    fun `a state unsaved for a week is pruned even when nothing saves`() =
        runTest {
            val store = store()
            save(store, "srv/old", "old")
            save(store, "srv/new", "new")
            stateFile("srv%2Fold").setLastModified(System.currentTimeMillis() - 8 * DAY_MS)
            stateFile("srv%2Fnew").setLastModified(System.currentTimeMillis() - 6 * DAY_MS)

            store.prune()

            assertNull(store.read("srv/old"))
            assertEquals("new", store.read("srv/new"))
        }

    @Test
    fun `a temp file orphaned by a killed write is pruned, a live one is not`() =
        runTest {
            val orphan = File(dir, "state1.tmp").apply { writeText("x") }
            orphan.setLastModified(System.currentTimeMillis() - 2 * HOUR_MS)
            val live = File(dir, "state2.tmp").apply { writeText("x") }

            store().prune()

            assertEquals(listOf(live.name), dir.list()!!.toList())
        }

    @Test
    fun `retaining servers drops only the removed servers' states, older formats included`() =
        runTest {
            val store = store()
            save(store, "srv/s1", "1")
            save(store, "srv2/s1", "2")
            val olderFormat = File(dir, "v1-srv%2Fs0.json").apply { writeText("0") }

            store.retainServers(setOf("srv2"))

            assertNull(store.read("srv/s1"))
            assertEquals(false, olderFormat.exists())
            assertEquals("2", store.read("srv2/s1"))
        }

    private fun stateFile(encodedChatId: String) = dir.listFiles()!!.single { it.name.endsWith("-$encodedChatId.json") }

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

    private companion object {
        const val HOUR_MS = 60L * 60 * 1000
        const val DAY_MS = 24 * HOUR_MS
    }
}
