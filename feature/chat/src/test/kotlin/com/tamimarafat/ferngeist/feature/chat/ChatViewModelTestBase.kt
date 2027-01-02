package com.tamimarafat.ferngeist.feature.chat

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.SavedStateHandle
import com.agentclientprotocol.model.ContentBlock
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpNetwork
import com.tamimarafat.ferngeist.acp.bridge.facade.HubChatPresence
import com.tamimarafat.ferngeist.acp.bridge.hub.ChatConnectionHub
import com.tamimarafat.ferngeist.acp.bridge.hub.ChatRegistration
import com.tamimarafat.ferngeist.core.common.blob.BlobCache
import com.tamimarafat.ferngeist.core.model.ChatLoadState
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.ChatPresence
import com.tamimarafat.ferngeist.core.model.ChatSessionFacadeFactory
import com.tamimarafat.ferngeist.core.model.ChatSessionSnapshot
import com.tamimarafat.ferngeist.core.model.MessageDeliveryStatus
import com.tamimarafat.ferngeist.core.model.NEW_SESSION_ARG
import com.tamimarafat.ferngeist.core.model.TurnKey
import com.tamimarafat.ferngeist.core.model.TurnTiming
import com.tamimarafat.ferngeist.core.model.content
import com.tamimarafat.ferngeist.core.model.repository.ChatCatalog
import com.tamimarafat.ferngeist.core.model.repository.ChatListings
import com.tamimarafat.ferngeist.core.model.repository.LaunchableTargetRepository
import com.tamimarafat.ferngeist.core.model.repository.TurnTimingRepository
import com.tamimarafat.ferngeist.feature.chat.activity.PhoneTurnClock
import com.tamimarafat.ferngeist.feature.chat.artifact.storage.ArtifactCache
import com.tamimarafat.ferngeist.feature.chat.deps.ChatLocalStores
import com.tamimarafat.ferngeist.feature.chat.deps.ChatRepositories
import com.tamimarafat.ferngeist.feature.chat.queue.ChatPromptArbiter
import com.tamimarafat.ferngeist.feature.chat.queue.PendingPromptStore
import com.tamimarafat.ferngeist.gateway.GatewayRepository
import com.tamimarafat.ferngeist.gateway.gatewayHttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import kotlin.io.path.createTempDirectory

/**
 * Shared infrastructure for [ChatViewModel] tests: a JUnit rule that swaps the main dispatcher
 * for a test dispatcher, a factory method for creating the view model with in-memory fakes,
 * and helper functions for building snapshots and echo messages.
 *
 * Individual test classes extend this base to avoid re-declaring the same fakes and helpers.
 */
@OptIn(ExperimentalCoroutinesApi::class)
open class ChatViewModelTestBase {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    /** Creates a view model with in-memory test doubles. */
    protected fun createViewModel(
        facadeFactory: ChatSessionFacadeFactory = FakeChatSessionFacadeFactory(),
        savedStateHandle: SavedStateHandle =
            SavedStateHandle(
                mapOf(
                    "serverId" to "server_1",
                    "sessionId" to "session_1",
                    "cwd" to "/",
                ),
            ),
        repositories: ChatRepositories = testRepositories(),
        stores: ChatLocalStores = testStores(),
        chatConnectionHub: ChatConnectionHub = newTestHub(),
    ): ChatViewModel =
        ChatViewModel(
            sessionFacadeFactory = facadeFactory,
            presence =
                HubChatPresence(
                    chatConnectionHub,
                    repositories.launchableTargetRepository,
                    FakeGatewayRepository(),
                    turnStatuses = MutableStateFlow(emptyMap()),
                ),
            repositories = repositories,
            stores = stores,
            ioDispatcher = mainDispatcherRule.dispatcher,
            savedStateHandle = savedStateHandle,
        )
}

/** In-memory repositories for a view model; each override replaces one collaborator. */
internal fun testRepositories(
    sessionRepository: ChatCatalog = FakeChatCatalog(),
    launchableTargetRepository: LaunchableTargetRepository = FakeLaunchableTargetRepository(),
): ChatRepositories =
    ChatRepositories(
        sessionRepository,
        launchableTargetRepository,
        InMemoryTurnTimingRepository(),
        // The stored rows stand in for the catalog's listings.
        object : ChatListings {
            override fun getSessions(serverId: String) = sessionRepository.getSessions(serverId)

            override fun observeSessionActivity() = sessionRepository.observeSessionActivity()
        },
        object : com.tamimarafat.ferngeist.core.model.repository.ProviderQuotas {
            override suspend fun fetch(serverId: String) = null
        },
    )

/** In-memory local stores for a view model; each override replaces one store. */
internal fun testStores(
    chatScrollStateStore: ChatScrollStateStore = InMemoryChatScrollStateStore(),
    pendingPromptStore: PendingPromptStore = InMemoryPendingPromptStore(),
    switcherHintStore: SwitcherHintStore = InMemorySwitcherHintStore(),
    recentSelectionStore: RecentSelectionStore = FakeRecentSelectionStore(),
    promptArbiter: ChatPromptArbiter = ChatPromptArbiter(pendingPromptStore),
): ChatLocalStores =
    ChatLocalStores(
        chatScrollStateStore,
        promptArbiter,
        switcherHintStore,
        recentSelectionStore,
        PhoneTurnClock(InMemoryPreferencesDataStore(), Json, testTargetData()),
        ArtifactCache(createTempDirectory("artifacts").toFile()),
        BlobCache(createTempDirectory("reply-blobs").toFile()),
    )

internal class InMemoryPreferencesDataStore : DataStore<Preferences> {
    private val mutex = Mutex()
    override val data = MutableStateFlow(emptyPreferences())

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
        mutex.withLock { transform(data.value).also { data.value = it } }
}

internal class InMemoryTurnTimingRepository : TurnTimingRepository {
    val timings = HashMap<Pair<String, String>, MutableMap<TurnKey, TurnTiming>>()

    override suspend fun retainTargets(ids: Set<String>) {
        timings.keys.removeAll { (serverId, _) -> serverId !in ids }
    }

    override suspend fun getTimings(
        serverId: String,
        sessionId: String,
    ): Map<TurnKey, TurnTiming> = timings[serverId to sessionId].orEmpty()

    override suspend fun record(
        serverId: String,
        sessionId: String,
        key: TurnKey,
        timing: TurnTiming,
    ) {
        timings.getOrPut(serverId to sessionId) { HashMap() }[key] = timing
    }
}

/**
 * Builds a hub over the test dispatcher scope with in-memory doubles for every
 * dependency, so presence tests can attach real transports.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun newTestHub(gatewayRepository: GatewayRepository = FakeGatewayRepository()): ChatConnectionHub =
    ChatConnectionHub(
        network = AcpNetwork(testHttpClient, FakeConnectivityObserver()),
        gatewayRepository = gatewayRepository,
        scope = CoroutineScope(UnconfinedTestDispatcher()),
    )

/** One client for every test hub, as in production. */
private val testHttpClient = gatewayHttpClient()

/** JUnit rule that swaps the main dispatcher for tests. */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    val dispatcher: TestDispatcher = StandardTestDispatcher(),
) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}

/**
 * Builds a [ChatSessionSnapshot] with [ChatLoadState.READY] and no error, suitable as a
 * baseline that individual tests override via [ChatSessionFacade.applySnapshot].
 */
internal fun readySnapshot(
    title: String? = null,
    messages: List<ChatMessage> = emptyList(),
    isStreaming: Boolean = false,
    dropsRepeatPrompts: Boolean? = false,
    turnRunning: Boolean = isStreaming,
): ChatSessionSnapshot =
    ChatSessionSnapshot(
        loadState = ChatLoadState.READY,
        messages = messages,
        isStreaming = isStreaming,
        turnRunning = turnRunning,
        configOptions = emptyList(),
        availableCommands = emptyList(),
        commandsAdvertised = false,
        error = null,
        usage = null,
        title = title,
        dropsRepeatPrompts = dropsRepeatPrompts,
    )

/** Convenience overload that accepts a single [ChatMessage] for the [ChatSessionSnapshot.messages] field. */
internal fun readySnapshot(message: ChatMessage): ChatSessionSnapshot = readySnapshot(messages = listOf(message))

/**
 * Builds a snapshot for a load that is still in flight: no messages, no error, and
 * [ChatLoadState.HYDRATING] — the shape the facade emits between a load starting and
 * its first transcript event.
 */
internal fun hydratingSnapshot(): ChatSessionSnapshot =
    ChatSessionSnapshot(
        loadState = ChatLoadState.HYDRATING,
        messages = emptyList(),
        isStreaming = false,
        configOptions = emptyList(),
        availableCommands = emptyList(),
        commandsAdvertised = false,
        error = null,
        usage = null,
    )

/**
 * Builds an echo [ChatMessage] with [MessageDeliveryStatus.SENT], simulating the server-side
 * echo that confirms a pending message was received.
 */
internal fun echoMessage(
    id: String = "server-echo-1",
    content: String = "hello world",
    clientId: String? = null,
): ChatMessage =
    ChatMessage(
        id = id,
        role = ChatMessage.Role.USER,
        contentBlocks = listOf(ContentBlock.Text(content)),
        status = MessageDeliveryStatus.SENT,
        clientId = clientId,
    )

/** The runtime's echo of this screen's pending prompt [content]: it carries the prompt's client id. */
internal fun ChatViewModel.echoOf(
    content: String,
    id: String = "server-echo-1",
): ChatMessage =
    echoMessage(
        id,
        content,
        state.value.pendingMessages
            .single { it.content == content }
            .clientId,
    )

/** Builds a [ChatSessionSnapshot] containing a single echo message. */
internal fun snapshotWithEcho(echo: ChatMessage): ChatSessionSnapshot = readySnapshot(message = echo)

/**
 * Screen-presence tests for [ChatViewModel] against a real [ChatConnectionHub].
 *
 * The view model is the hub's screen-presence writer: opening a real session
 * publishes [ChatPresence] (screen open); a create-on-arrival chat stays absent
 * until the facade mints a real [ChatSessionFacade.liveChatId]; clearing drops
 * on-screen presence while a transport-attached entry survives pooled as the
 * notification tap target.
 *
 * ponytail: co-located in the shared base file (instead of its own *Test.kt)
 * so the Task-4 commit can stay limited to the three brief-listed files.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelPresenceTest : ChatViewModelTestBase() {
    @Test
    fun `opening a real session chat publishes hub presence`() =
        runTest {
            val hub = newTestHub()
            val viewModel =
                createViewModel(
                    chatConnectionHub = hub,
                    savedStateHandle =
                        SavedStateHandle(
                            mapOf(
                                "serverId" to "server_1",
                                "sessionId" to "session_1",
                                "cwd" to "/",
                            ),
                        ),
                )
            advanceUntilIdle()

            assertTrue(hub.isTracked("server_1", "session_1"))
            assertEquals(
                ChatPresence(serverId = "server_1", sessionId = "session_1", cwd = "/"),
                hub.onScreenChat.value,
            )

            viewModel.clearForTest()
        }

    @Test
    fun `create on arrival chat publishes presence only after a real liveChatId arrives`() =
        runTest {
            val hub = newTestHub()
            val facadeFactory = FakeChatSessionFacadeFactory()
            val viewModel =
                createViewModel(
                    chatConnectionHub = hub,
                    facadeFactory = facadeFactory,
                    savedStateHandle =
                        SavedStateHandle(
                            mapOf(
                                "serverId" to "server_1",
                                "sessionId" to NEW_SESSION_ARG,
                                "cwd" to "/",
                            ),
                        ),
                )
            advanceUntilIdle()

            // The __new__ sentinel is a nav placeholder, not a chat identity:
            // nothing may be tracked or on screen until the facade mints a real id.
            assertFalse(hub.isTracked("server_1", NEW_SESSION_ARG))
            assertNull(hub.onScreenChat.value)

            facadeFactory.lastFacade.value!!.emitLiveChatId("server_1/session_minted")
            advanceUntilIdle()

            assertTrue(hub.isTracked("server_1", "session_minted"))
            assertEquals(
                ChatPresence(serverId = "server_1", sessionId = "session_minted", cwd = "/"),
                hub.onScreenChat.value,
            )

            viewModel.clearForTest()
        }

    @Test
    fun `an existing chat stays on its own session whatever id the facade reports`() =
        runTest {
            val hub = newTestHub()
            val facadeFactory = FakeChatSessionFacadeFactory()
            val viewModel =
                createViewModel(
                    chatConnectionHub = hub,
                    facadeFactory = facadeFactory,
                    savedStateHandle =
                        SavedStateHandle(
                            mapOf(
                                "serverId" to "server_1",
                                "sessionId" to "session_1",
                                "cwd" to "/",
                            ),
                        ),
                )
            advanceUntilIdle()

            // Opening session_1 must never land the user in another session's chat.
            facadeFactory.lastFacade.value!!.emitLiveChatId("server_1/session_2")
            advanceUntilIdle()

            assertEquals(
                ChatPresence(serverId = "server_1", sessionId = "session_1", cwd = "/"),
                hub.onScreenChat.value,
            )
            assertFalse(hub.isTracked("server_1", "session_2"))

            viewModel.clearForTest()
            assertNull(hub.onScreenChat.value)
        }

    @Test
    fun `clearing the screen drops on screen presence but keeps a transport attached entry pooled`() =
        runTest {
            val hub = newTestHub()
            // The real flow attaches the transport first (facade register); the
            // view model's init then flips the same entry to screen-open.
            hub.register(
                serverId = "server_1",
                sessionId = "session_1",
                registration =
                    ChatRegistration(
                        gatewaySessionId = "gateway-session-1",
                        gatewaySourceId = "gateway-1",
                        agentId = "agent-1",
                        cwd = "/",
                        isConnected = { false },
                        isStreaming = { false },
                        manager = hub.acquireChatManager("srv"),
                    ),
            )
            val viewModel =
                createViewModel(
                    chatConnectionHub = hub,
                    savedStateHandle =
                        SavedStateHandle(
                            mapOf(
                                "serverId" to "server_1",
                                "sessionId" to "session_1",
                                "cwd" to "/",
                            ),
                        ),
                )
            advanceUntilIdle()

            assertTrue(hub.isTracked("server_1", "session_1"))
            assertEquals("session_1", hub.onScreenChat.value?.sessionId)

            viewModel.clearForTest()

            // Leaving the screen drops screen presence only; the pooled transport
            // entry survives as the notification tap target until evict/close.
            assertNull(hub.onScreenChat.value)
            assertTrue(hub.isTracked("server_1", "session_1"))
            assertEquals("session_1", hub.tapTarget.value?.sessionId)
        }
}

/**
 * Invokes the protected [androidx.lifecycle.ViewModel.onCleared] the way a
 * [androidx.lifecycle.ViewModelStore] clear would, so close semantics are
 * testable. [ChatViewModel] is final and onCleared is protected, so reflection
 * is the deterministic seam (mirrors the hub test suite's manager-state helper).
 */
internal fun ChatViewModel.clearForTest() {
    val onCleared = ChatViewModel::class.java.getDeclaredMethod("onCleared")
    onCleared.isAccessible = true
    onCleared.invoke(this)
}
