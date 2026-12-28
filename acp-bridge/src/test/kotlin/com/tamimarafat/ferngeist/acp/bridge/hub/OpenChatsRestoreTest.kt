package com.tamimarafat.ferngeist.acp.bridge.hub

import com.tamimarafat.ferngeist.acp.bridge.ConnectivityObserverStub
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpNetwork
import com.tamimarafat.ferngeist.acp.bridge.connection.testHttpClient
import com.tamimarafat.ferngeist.acp.bridge.session.AppSessionEvent
import com.tamimarafat.ferngeist.core.model.chatIdFor
import com.tamimarafat.ferngeist.gateway.GatewaySessionSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class OpenChatsRestoreTest {
    @Test
    fun `open chats come back cold after process death and leave once closed`() =
        runTest {
            val dir = Files.createTempDirectory("chat-state").toFile()
            hubOver(dir).chatScreenOpened("srv", "s1", "/work")
            advanceUntilIdle()
            val key = chatIdFor("srv", "s1")

            val restarted = hubOver(dir)
            advanceUntilIdle()
            assertEquals(setOf(key), restarted.trackedChatIds.value)
            assertNull("restored chats stay cold until opened", restarted.managerFor(key))
            assertEquals(key, restarted.tapTarget.value?.let { chatIdFor(it.serverId, it.sessionId) })

            restarted.close(key)
            advanceUntilIdle()
            assertEquals(emptySet<String>(), hubOver(dir).trackedChatIds.value)
            dir.deleteRecursively()
        }

    @Test
    fun `restored chats hold no transport so a new chat does not evict them`() =
        runTest {
            val dir = Files.createTempDirectory("chat-state").toFile()
            val before = hubOver(dir)
            listOf("s1", "s2", "s3").forEach { before.chatScreenOpened("srv", it, "/work") }
            advanceUntilIdle()

            val restarted = hubOver(dir)
            advanceUntilIdle()
            restarted.registerChat(sessionId = "s4")
            advanceUntilIdle()

            val expected = listOf("s1", "s2", "s3", "s4").mapTo(HashSet()) { chatIdFor("srv", it) }
            assertEquals(expected, hubOver(dir).trackedChatIds.value)
            dir.deleteRecursively()
        }

    @Test
    fun `closing a restored chat deletes the gateway session that runs it`() =
        runTest {
            val dir = Files.createTempDirectory("chat-state").toFile()
            hubOver(dir).chatScreenOpened("srv", "s1", "/work")
            advanceUntilIdle()
            val running = GatewaySessionSummary("g-1", "r-1", "agent-1", "active", acpSessionIds = listOf("s1"))
            val repo = FakeGatewayRepo().apply { sessions = listOf(running) }

            val restarted = hubOver(dir, repo)
            advanceUntilIdle()
            val closed = restarted.closeSession("srv", "s1", GatewayEndpoint("http", "gw", "cred"))

            assertTrue(closed)
            assertEquals(listOf("g-1"), repo.closed)
            assertEquals(emptySet<String>(), restarted.trackedChatIds.value)
            dir.deleteRecursively()
        }

    @Test
    fun `a restored chat stays tracked when the gateway listing fails`() =
        runTest {
            val dir = Files.createTempDirectory("chat-state").toFile()
            hubOver(dir).chatScreenOpened("srv", "s1", "/work")
            advanceUntilIdle()
            val repo = FakeGatewayRepo().apply { listFailure = IOException("offline") }

            val restarted = hubOver(dir, repo)
            advanceUntilIdle()
            val _ = runCatching { restarted.closeSession("srv", "s1", GatewayEndpoint("http", "gw", "cred")) }
            advanceUntilIdle()

            assertEquals(setOf(chatIdFor("srv", "s1")), hubOver(dir).trackedChatIds.value)
            dir.deleteRecursively()
        }

    @Test
    fun `a restored chat opened and closed offline stays in the switcher`() =
        runTest {
            val dir = Files.createTempDirectory("chat-state").toFile()
            hubOver(dir).chatScreenOpened("srv", "s1", "/work")
            advanceUntilIdle()

            val restarted = hubOver(dir)
            advanceUntilIdle()
            restarted.chatScreenOpened("srv", "s1", "/work")
            restarted.chatScreenClosed("srv", "s1")
            advanceUntilIdle()

            assertEquals(setOf(chatIdFor("srv", "s1")), hubOver(dir).trackedChatIds.value)
            dir.deleteRecursively()
        }

    @Test
    fun `an unreadable open-chat list is not overwritten by the chats opened after it`() =
        runTest {
            val dir = Files.createTempDirectory("chat-state").toFile()
            hubOver(dir).chatScreenOpened("srv", "s1", "/work")
            advanceUntilIdle()
            val list = dir.listFiles { file -> file.name.endsWith(".list") }!!.single()
            list.setReadable(false)
            // A privileged runner reads through the permission; there is no unreadable file to test.
            assumeFalse(list.canRead())

            hubOver(dir).chatScreenOpened("srv", "s2", "/work")
            advanceUntilIdle()
            list.setReadable(true)

            assertEquals(setOf(chatIdFor("srv", "s1")), hubOver(dir).trackedChatIds.value)
            dir.deleteRecursively()
        }

    /** A new hub over the same directory is the app after a process kill. */
    @Test
    fun `a chat saved before process death paints from the runtime its connection then attaches to`() =
        runTest {
            val dir = Files.createTempDirectory("chat-state").toFile()
            val before = hubOver(dir)
            val runtime = before.runtimeFor("srv", "s1")
            runtime.onEvent(AppSessionEvent.SessionInfoUpdated(title = "kept", updatedAt = null))
            before.registerChat(sessionId = "s1", snapshot = runtime.snapshot)
            advanceUntilIdle()

            val restarted = hubOver(dir)
            assertEquals("kept", restarted.lastSnapshot("srv", "s1")?.title)
            val attached = restarted.runtimeFor("srv", "s1")
            assertEquals("kept", attached.snapshot.value.title)
            assertNull("an unsaved chat has nothing to paint", restarted.lastSnapshot("srv", "s2"))
            dir.deleteRecursively()
        }

    @Test
    fun `an unreadable saved state leaves the chat available for a fresh load`() =
        runTest {
            val dir = Files.createTempDirectory("chat-state").toFile()
            val before = hubOver(dir)
            val runtime = before.runtimeFor("srv", "s1")
            runtime.onEvent(AppSessionEvent.SessionInfoUpdated(title = "kept", updatedAt = null))
            before.registerChat(sessionId = "s1", snapshot = runtime.snapshot)
            advanceUntilIdle()
            val state = dir.listFiles { file -> file.name.endsWith(".json") }!!.single()
            state.delete()
            state.mkdir()

            val restarted = hubOver(dir)
            assertNull(restarted.lastSnapshot("srv", "s1"))
            val attached = restarted.runtimeFor("srv", "s1")
            assertNull(attached.snapshot.value.title)
            dir.deleteRecursively()
        }

    @Test
    fun `a removed server's chats close and their saved state goes, other servers' stay`() =
        runTest {
            val dir = Files.createTempDirectory("chat-state").toFile()
            val hub = hubOver(dir)
            listOf("gone", "kept").forEach { server ->
                val runtime = hub.runtimeFor(server, "s1")
                runtime.onEvent(AppSessionEvent.SessionInfoUpdated(title = server, updatedAt = null))
                hub.registerChat(serverId = server, sessionId = "s1", snapshot = runtime.snapshot)
            }
            advanceUntilIdle()

            hub.retainServers(setOf("kept"))
            advanceUntilIdle()

            assertEquals(setOf(chatIdFor("kept", "s1")), hub.trackedChatIds.value)
            val restarted = hubOver(dir)
            assertNull(restarted.lastSnapshot("gone", "s1"))
            assertEquals("kept", restarted.lastSnapshot("kept", "s1")?.title)
            dir.deleteRecursively()
        }

    /** A new hub over the same [dir] is the app after a process kill: each process builds its own persistence. */
    private fun TestScope.hubOver(
        dir: File,
        repo: FakeGatewayRepo = FakeGatewayRepo(),
    ) = ChatConnectionHub(
        network = AcpNetwork(testHttpClient, ConnectivityObserverStub(initialState = true)),
        gatewayRepository = repo,
        scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        persistence = HubPersistence(dir, MutableStateFlow(true), UnconfinedTestDispatcher(testScheduler)),
    )
}
