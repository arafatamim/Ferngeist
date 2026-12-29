package com.tamimarafat.ferngeist.acp.bridge.hub

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.model.AgentCapabilities
import com.tamimarafat.ferngeist.acp.bridge.ConnectivityObserverStub
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpConnection
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpConnectionState
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpManagerEvent
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpNetwork
import com.tamimarafat.ferngeist.acp.bridge.connection.testHttpClient
import com.tamimarafat.ferngeist.acp.bridge.session.SessionLoadState
import com.tamimarafat.ferngeist.acp.bridge.session.SessionSnapshot
import com.tamimarafat.ferngeist.core.model.TurnStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.time.Duration.Companion.minutes

@OptIn(ExperimentalCoroutinesApi::class, UnstableApi::class)
class IdleDisconnectTest {
    @get:Rule val folder = TemporaryFolder()

    private val foreground = MutableStateFlow(true)
    private val idle = SessionSnapshot("s1", loadState = SessionLoadState.READY, turnStatus = TurnStatus.FINISHED)
    private val snapshot = MutableStateFlow(idle)

    @Test
    fun `an idle chat off screen disconnects after the timeout`() =
        runTest {
            val chat = connectedChat(openHub())

            advanceTimeBy(idleTimeout)
            assertTrue(chat.isConnected)
            runCurrent()
            assertFalse(chat.isConnected)
        }

    @Test
    fun `a chat being viewed stays connected until the app is left`() =
        runTest {
            val hub = openHub()
            val chat = connectedChat(hub)
            hub.chatScreenOpened("srv", "s1", "/w")

            advanceTimeBy(idleTimeout * 4)
            assertTrue(chat.isConnected)

            foreground.value = false
            advanceTimeBy(idleTimeout + 1.minutes)
            assertFalse(chat.isConnected)
        }

    @Test
    fun `a running or waiting turn holds the connection and its end starts the wait`() =
        runTest {
            snapshot.value = idle.copy(turnStatus = TurnStatus.WORKING)
            val chat = connectedChat(openHub())
            advanceTimeBy(idleTimeout * 4)
            snapshot.value = idle.copy(turnStatus = TurnStatus.NEEDS_ATTENTION)
            advanceTimeBy(idleTimeout * 4)
            assertTrue(chat.isConnected)

            snapshot.value = idle
            advanceTimeBy(idleTimeout - 1.minutes)
            assertTrue(chat.isConnected)
            advanceTimeBy(2.minutes)
            assertFalse(chat.isConnected)
        }

    @Test
    fun `an update from the agent restarts the wait`() =
        runTest {
            val chat = connectedChat(openHub())
            advanceTimeBy(idleTimeout - 1.minutes)
            snapshot.value = idle.copy(title = "Renamed")
            advanceTimeBy(idleTimeout - 1.minutes)
            assertTrue(chat.isConnected)
            advanceTimeBy(2.minutes)
            assertFalse(chat.isConnected)
        }

    @Test
    fun `an agent that cannot reattach a session is never hung up`() =
        runTest {
            val chat = connectedChat(openHub(), AgentCapabilities(loadSession = false))
            advanceTimeBy(idleTimeout * 4)
            assertTrue(chat.isConnected)
        }

    @Test
    fun `only a hung-up chat still on screen asks to reopen when the app returns`() =
        runTest {
            val hub = openHub()
            val chat = connectedChat(hub)
            val events = mutableListOf<AcpManagerEvent>()
            backgroundScope.launch { chat.events.collect { events += it } }
            hub.chatScreenOpened("srv", "s1", "/w")

            foreground.value = false
            advanceTimeBy(idleTimeout + 1.minutes)
            assertEquals(0, events.count { it is AcpManagerEvent.ReopenRequested })
            foreground.value = true
            runCurrent()
            assertEquals(1, events.count { it is AcpManagerEvent.ReopenRequested })

            // Hung up by the user this time, so coming back leaves it alone.
            chat.forceConnectionState(AcpConnectionState.Connected)
            foreground.value = false
            runCurrent()
            chat.disconnect()
            runCurrent()
            foreground.value = true
            runCurrent()
            assertEquals(1, events.count { it is AcpManagerEvent.ReopenRequested })
        }

    private fun TestScope.openHub() =
        ChatConnectionHub(
            network = AcpNetwork(testHttpClient, ConnectivityObserverStub(initialState = true)),
            gatewayRepository = FakeGatewayRepo(),
            scope = backgroundScope,
            persistence = HubPersistence(folder.root, foreground, StandardTestDispatcher(testScheduler)),
        )

    private fun TestScope.connectedChat(
        hub: ChatConnectionHub,
        capabilities: AgentCapabilities = AgentCapabilities(loadSession = true),
    ): AcpConnection {
        val connection = hub.acquireChatManager("srv")
        val field = AcpConnection::class.java.getDeclaredField("_agentCapabilities")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (field.get(connection) as MutableStateFlow<AgentCapabilities?>).value = capabilities
        connection.forceConnectionState(AcpConnectionState.Connected)
        hub.registerChat(sessionId = "s1", manager = connection, snapshot = snapshot)
        runCurrent()
        return connection
    }
}
