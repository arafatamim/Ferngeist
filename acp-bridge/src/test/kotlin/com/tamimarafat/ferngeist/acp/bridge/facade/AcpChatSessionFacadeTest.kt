package com.tamimarafat.ferngeist.acp.bridge.facade

import com.tamimarafat.ferngeist.acp.bridge.ConnectivityObserverStub
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpConnection
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpManagerEvent
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpNetwork
import com.tamimarafat.ferngeist.acp.bridge.connection.ConnectivityObserver
import com.tamimarafat.ferngeist.acp.bridge.connection.gateway.LaunchRepositories
import com.tamimarafat.ferngeist.acp.bridge.connection.testHttpClient
import com.tamimarafat.ferngeist.acp.bridge.hub.ChatConnectionSurface
import com.tamimarafat.ferngeist.acp.bridge.hub.ChatRegistration
import com.tamimarafat.ferngeist.acp.bridge.session.SessionLoadState
import com.tamimarafat.ferngeist.acp.bridge.session.SessionSnapshot
import com.tamimarafat.ferngeist.core.model.ChatFileContents
import com.tamimarafat.ferngeist.core.model.GatewayAgentBinding
import com.tamimarafat.ferngeist.core.model.GatewaySource
import com.tamimarafat.ferngeist.core.model.GatewayWorkspaceConnection
import com.tamimarafat.ferngeist.core.model.LaunchableTarget
import com.tamimarafat.ferngeist.core.model.NEW_SESSION_ARG
import com.tamimarafat.ferngeist.core.model.PromptExtras
import com.tamimarafat.ferngeist.core.model.TurnActivity
import com.tamimarafat.ferngeist.core.model.TurnStatus
import com.tamimarafat.ferngeist.core.model.artifact.ChatArtifactMetadata
import com.tamimarafat.ferngeist.core.model.git.ProjectGitTarget
import com.tamimarafat.ferngeist.core.model.repository.GatewaySourceRepository
import com.tamimarafat.ferngeist.core.model.repository.LaunchableTargetRepository
import com.tamimarafat.ferngeist.gateway.GatewayAgent
import com.tamimarafat.ferngeist.gateway.GatewayConnectResponse
import com.tamimarafat.ferngeist.gateway.GatewayCreateWorktreeRequest
import com.tamimarafat.ferngeist.gateway.GatewayCustomAgentRequest
import com.tamimarafat.ferngeist.gateway.GatewayFileList
import com.tamimarafat.ferngeist.gateway.GatewayFileStat
import com.tamimarafat.ferngeist.gateway.GatewayGitCommitFiles
import com.tamimarafat.ferngeist.gateway.GatewayGitLog
import com.tamimarafat.ferngeist.gateway.GatewayGitRefs
import com.tamimarafat.ferngeist.gateway.GatewayProtocol
import com.tamimarafat.ferngeist.gateway.GatewayRemoteStatus
import com.tamimarafat.ferngeist.gateway.GatewayRepository
import com.tamimarafat.ferngeist.gateway.GatewayRequestException
import com.tamimarafat.ferngeist.gateway.GatewaySessionAttachResponse
import com.tamimarafat.ferngeist.gateway.GatewaySessionSummary
import com.tamimarafat.ferngeist.gateway.GatewayStatus
import com.tamimarafat.ferngeist.gateway.workspace.GatewayDiffQuery
import com.tamimarafat.ferngeist.gateway.workspace.GatewayLogQuery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.OutputStream

/**
 * Facade behavior against a recording [ChatConnectionSurface] and a fake gateway.
 *
 * Transport-free paths use a disconnected manager. Authentication regressions install a
 * real SDK client over [ChatAuthTransport], so create-on-arrival and retry exercise the
 * same facade and gateway code as a connected chat. Hub registration and snapshots
 * retain their broader coverage in ChatConnectionHubTest and ChatViewModel tests.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AcpChatSessionFacadeTest {
    private class RecordingSurface : ChatConnectionSurface {
        val abandoned = mutableListOf<AcpConnection>()

        /** What the hub restored for the chat from before the process died. */
        var saved: SessionSnapshot? = null

        override fun chatManagerFor(
            serverId: String,
            sessionId: String,
        ): AcpConnection = TODO("unused in facade attendance tests")

        override fun abandon(manager: AcpConnection) {
            abandoned += manager
        }

        override fun trackedSessionIds(): Set<String> = emptySet()

        override suspend fun lastSnapshot(
            serverId: String,
            sessionId: String,
        ): SessionSnapshot? = saved

        override fun register(
            serverId: String,
            sessionId: String,
            registration: ChatRegistration,
        ): String = "$serverId/$sessionId"

        override fun refresh() = Unit

        override suspend fun resolveSessionTitle(
            serverId: String,
            sessionId: String,
            cwd: String?,
        ): String? = null
    }

    private class FakeLaunchableTargets : LaunchableTargetRepository {
        var target: LaunchableTarget? = null
        var preferredMethod: String? = null

        override fun getTargets(): Flow<List<LaunchableTarget>> = flowOf(listOfNotNull(target))

        override suspend fun getTarget(id: String): LaunchableTarget? = target

        override suspend fun updatePreferredAuthMethod(
            targetId: String,
            methodId: String,
        ) {
            preferredMethod = methodId
        }

        override suspend fun deleteTarget(id: String) = Unit
    }

    private class FakeGatewaySources : GatewaySourceRepository {
        override fun getGateways(): Flow<List<GatewaySource>> = flowOf(emptyList())

        override suspend fun addGateway(gateway: GatewaySource) = Unit

        override suspend fun updateGateway(gateway: GatewaySource) = Unit

        override suspend fun deleteGateway(id: String) = Unit

        override suspend fun getGateway(id: String): GatewaySource? = null

        override suspend fun getGatewayByGatewayId(gatewayId: String): GatewaySource? = null
    }

    private class FakeGatewayRepo : GatewayRepository {
        /** Connect failures, so a test can drive the facade's error surfacing. */
        var connectFailure: Exception? = null
        var connectCalls = 0
        val attachedSessionIds = mutableListOf<String>()

        override suspend fun fetchStatus(
            scheme: String,
            host: String,
        ): GatewayStatus =
            GatewayStatus(
                name = "gw",
                version = "1.0",
                protocolVersion = GatewayProtocol.CURRENT,
                remote = GatewayRemoteStatus(configured = true),
            )

        override suspend fun connectAgent(
            gatewaySource: GatewaySource,
            binding: GatewayAgentBinding,
        ): GatewayConnectResponse {
            connectCalls += 1
            connectFailure?.let { throw it }
            return GatewayConnectResponse(
                runtimeId = "rt-1",
                sessionId = "s-new",
                attachToken = "token",
                webSocketUrl = "ws://gw/v1/acp/rt-1",
            )
        }

        override suspend fun createWorktree(
            scheme: String,
            host: String,
            gatewayCredential: String,
            request: GatewayCreateWorktreeRequest,
        ) = TODO("unused in facade tests")

        override suspend fun listWorktrees(
            scheme: String,
            host: String,
            gatewayCredential: String,
            repo: String?,
        ) = TODO("unused in facade tests")

        override suspend fun findMissingPaths(
            scheme: String,
            host: String,
            gatewayCredential: String,
            paths: List<String>,
        ): List<String> = TODO("unused in facade tests")

        override suspend fun fetchRepoRefs(
            scheme: String,
            host: String,
            gatewayCredential: String,
            repo: String,
        ) = TODO("unused in facade tests")

        override suspend fun deleteWorktree(
            scheme: String,
            host: String,
            gatewayCredential: String,
            worktreeId: String,
            force: Boolean,
        ) = TODO("unused in facade tests")

        override suspend fun startPairing(
            scheme: String,
            host: String,
        ) = TODO("unused in facade tests")

        override suspend fun provisionDevice(
            scheme: String,
            adminHost: String,
            adminToken: String,
            deviceName: String,
        ) = TODO("unused in facade tests")

        override suspend fun completePairing(
            scheme: String,
            host: String,
            challengeId: String,
            code: String,
            deviceName: String,
        ) = TODO("unused in facade tests")

        override suspend fun refreshCredential(
            scheme: String,
            host: String,
            gatewayCredential: String,
        ) = TODO("unused in facade tests")

        override suspend fun fetchAgents(
            scheme: String,
            host: String,
            gatewayCredential: String,
        ) = TODO("unused in facade tests")

        override suspend fun restartRuntime(
            gatewaySource: GatewaySource,
            runtimeId: String,
            envVars: Map<String, String>,
            installTargetId: String,
        ) = TODO("unused in facade tests")

        override suspend fun fetchRuntimeLogs(
            scheme: String,
            host: String,
            gatewayCredential: String,
            runtimeId: String,
        ) = TODO("unused in facade tests")

        // An older gateway without the one-call attach, so launches take the status/list/connect path.
        override suspend fun attachSession(
            gatewaySource: GatewaySource,
            binding: GatewayAgentBinding,
            acpSessionId: String,
        ): GatewaySessionAttachResponse {
            attachedSessionIds += acpSessionId
            throw GatewayRequestException(statusCode = 404, message = "not found")
        }

        override suspend fun resumeSession(
            scheme: String,
            host: String,
            gatewayCredential: String,
            sessionId: String,
        ) = TODO("unused in facade tests")

        override suspend fun listGatewaySessions(
            scheme: String,
            host: String,
            gatewayCredential: String,
        ): List<GatewaySessionSummary> = emptyList()

        override suspend fun closeSession(
            scheme: String,
            host: String,
            gatewayCredential: String,
            sessionId: String,
        ) = Unit

        override suspend fun getPushConfig(
            scheme: String,
            host: String,
            gatewayCredential: String,
        ): com.tamimarafat.ferngeist.gateway.GatewayPushConfig = TODO()

        override suspend fun registerPushSubscription(
            scheme: String,
            host: String,
            gatewayCredential: String,
            subscription: com.tamimarafat.ferngeist.gateway.GatewayPushSubscription,
        ) = Unit

        override suspend fun fetchGitStatus(
            connection: ProjectGitTarget,
            compare: String?,
        ) = TODO("unused in facade tests")

        override suspend fun fetchGitDiff(
            connection: ProjectGitTarget,
            query: GatewayDiffQuery,
        ) = TODO("unused in facade tests")

        override suspend fun fetchGitLog(
            connection: ProjectGitTarget,
            query: GatewayLogQuery,
        ): GatewayGitLog = TODO("unused in facade tests")

        override suspend fun fetchGitRefs(connection: ProjectGitTarget): GatewayGitRefs =
            TODO("unused in facade attendance tests")

        override suspend fun fetchGitCommit(
            connection: ProjectGitTarget,
            sha: String,
        ): GatewayGitCommitFiles = TODO("unused in facade tests")

        override suspend fun fetchFile(
            scheme: String,
            host: String,
            gatewayCredential: String,
            path: String,
        ): ChatFileContents = error("Unused")

        override suspend fun downloadFile(
            connection: ProjectGitTarget,
            path: String,
            destination: OutputStream,
            ifNoneMatch: String?,
        ): ChatArtifactMetadata? = error("Unused")

        override suspend fun statFiles(
            connection: ProjectGitTarget,
            paths: List<String>,
        ): List<GatewayFileStat> = error("Unused")

        override suspend fun fetchFileList(
            connection: GatewayWorkspaceConnection,
            acpSessionId: String?,
        ): GatewayFileList = TODO("unused in facade tests")

        override suspend fun createCustomAgent(
            scheme: String,
            host: String,
            gatewayCredential: String,
            request: GatewayCustomAgentRequest,
        ): GatewayAgent = TODO("unused in facade tests")

        override suspend fun deleteCustomAgent(
            scheme: String,
            host: String,
            gatewayCredential: String,
            agentId: String,
        ) = TODO("unused in facade tests")

        override suspend fun stopAgent(
            scheme: String,
            host: String,
            gatewayCredential: String,
            agentId: String,
        ) = TODO("unused in facade tests")
    }

    private fun newManager(scope: CoroutineScope): AcpConnection =
        AcpConnection(
            network = AcpNetwork(testHttpClient, ConnectivityObserverStub(initialState = true)),
            resumeAttachToken = { _, _ -> error("no gateway resume in this test") },
            scope = scope,
        )

    private fun gatewayTarget(): LaunchableTarget.GatewayAgent =
        LaunchableTarget.GatewayAgent(
            binding = GatewayAgentBinding(id = "srv", name = "srv", gatewaySourceId = "src", agentId = "agent-1"),
            gatewaySource =
                GatewaySource(
                    id = "src",
                    name = "gw",
                    scheme = "http",
                    host = "gw",
                    gatewayCredential = "cred",
                ),
        )

    private fun newFacade(
        surface: RecordingSurface,
        scope: CoroutineScope,
        manager: AcpConnection = newManager(scope),
        targets: LaunchableTargetRepository = FakeLaunchableTargets(),
        repo: GatewayRepository = FakeGatewayRepo(),
    ): AcpChatSessionFacade =
        AcpChatSessionFacade(
            scope = scope,
            connectionManager = manager,
            repositories =
                LaunchRepositories(
                    gatewayRepository = repo,
                    gatewaySourceRepository = FakeGatewaySources(),
                    launchableTargetRepository = targets,
                ),
            opening = ChatOpening(serverId = "srv", sessionId = "__new__", cwd = "/work"),
            hub = surface,
            gatewayTurns = MutableStateFlow(emptyMap()),
        )

    /** A facade whose session is created and authenticated over [transport]'s SDK wire. */
    private suspend fun TestScope.readyFacade(
        transport: ChatAuthTransport,
        manager: AcpConnection = newManager(backgroundScope),
    ): AcpChatSessionFacade {
        transport.install(manager, backgroundScope)
        val facade = newFacade(RecordingSurface(), backgroundScope, manager)
        facade.loadSession()
        var authenticated = false
        backgroundScope.launch {
            facade.authenticate("login")
            authenticated = true
        }
        awaitRealWork { authenticated && facade.sessionSnapshot.value != null }
        assertTrue(authenticated)
        assertNull(facade.authentication.value)
        assertNotNull(facade.sessionSnapshot.value)
        return facade
    }

    @Test
    fun `a turn the gateway still runs paints as running over an idle restored chat`() =
        runTest {
            val surface = RecordingSurface().apply { saved = SessionSnapshot("s1", loadState = SessionLoadState.READY) }
            val gatewayTurns = MutableStateFlow(mapOf("srv/s1" to TurnActivity(TurnStatus.WORKING)))
            val facade =
                AcpChatSessionFacade(
                    scope = backgroundScope,
                    connectionManager = newManager(backgroundScope),
                    repositories = LaunchRepositories(FakeGatewayRepo(), FakeGatewaySources(), FakeLaunchableTargets()),
                    opening = ChatOpening(serverId = "srv", sessionId = "s1", cwd = "/work"),
                    hub = surface,
                    gatewayTurns = gatewayTurns,
                )

            assertTrue(facade.cachedSnapshot()!!.turnRunning)
            surface.saved = checkNotNull(surface.saved).copy(turnUnresolved = true)
            assertFalse("the gateway confirmed it", checkNotNull(facade.cachedSnapshot()).turnUnresolved)
            gatewayTurns.value = emptyMap()
            assertTrue("the cache alone cannot confirm it", checkNotNull(facade.cachedSnapshot()).turnUnresolved)
            surface.saved = checkNotNull(surface.saved).copy(turnUnresolved = false)
            gatewayTurns.value = mapOf("srv/s1" to TurnActivity(TurnStatus.FINISHED))
            assertFalse(facade.cachedSnapshot()!!.turnRunning)
            gatewayTurns.value = mapOf("srv/other" to TurnActivity(TurnStatus.WORKING))
            assertFalse("another chat's turn is not this one's", facade.cachedSnapshot()!!.turnRunning)
        }

    @Test
    fun `invalid prompt response surfaces the agent message with a useful classification`() =
        runTest(UnconfinedTestDispatcher()) {
            val transport = ChatAuthTransport().apply { promptFailure = "Unsupported model" }
            val facade = readyFacade(transport)
            val error = async(start = CoroutineStart.UNDISPATCHED) { facade.operationError.first() }

            val sent = facade.sendMessage("hello", emptyList(), emptyList(), "client-1", PromptExtras())
            assertFalse(sent)
            assertNull(facade.authentication.value)
            assertEquals(1, transport.prompts)
            val actual = error.await()
            assertEquals("Send failed: invalid parameters. Unsupported model", actual.message)
        }

    @Test
    fun `send after a transport reset reattaches the session before prompting`() =
        runTest(UnconfinedTestDispatcher()) {
            val transport =
                ChatAuthTransport().apply {
                    loadable = true
                    promptFailure = "after reattach"
                }
            val manager = newManager(backgroundScope)
            val facade = readyFacade(transport, manager)
            val error = async(start = CoroutineStart.UNDISPATCHED) { facade.operationError.first() }

            // What a transport reset does: SDK sessions dropped, bridges kept.
            manager.sessions.detachAllSessions()
            facade.sendMessage("hello", emptyList(), emptyList(), "client-1", PromptExtras())

            assertEquals(1, transport.loads)
            assertEquals("the prompt must reach the agent, not die on a missing SDK session", 1, transport.prompts)
            assertEquals("Send failed: invalid parameters. after reattach", error.await().message)
        }

    @Test
    fun `connection lost mid-prompt ends the turn and reports the disconnect`() =
        runTest(UnconfinedTestDispatcher()) {
            val transport = ChatAuthTransport().apply { dropOnPrompt = true }
            val facade = readyFacade(transport)
            val error = async(start = CoroutineStart.UNDISPATCHED) { facade.operationError.first() }

            val sent = facade.sendMessage("hello", emptyList(), emptyList(), "client-1", PromptExtras())

            assertFalse(sent)
            assertEquals(1, transport.prompts)
            assertEquals("Not connected to the ACP server", error.await().message)
            assertFalse("the turn must not stay streaming", facade.sessionSnapshot.value!!.isStreaming)
        }

    @Test
    fun `create auth challenge stays recoverable without a load failure`() =
        runTest(UnconfinedTestDispatcher()) {
            val manager = newManager(backgroundScope)
            val transport = ChatAuthTransport()
            transport.install(manager, backgroundScope)
            val facade = newFacade(RecordingSurface(), backgroundScope, manager)
            val failures = mutableListOf<String>()
            backgroundScope.launch { facade.loadFailed.collect { failures += it } }

            facade.loadSession()

            val challenge = requireNotNull(facade.authentication.value)
            assertEquals("Auth Agent", challenge.agentName)
            assertEquals(listOf("login", "terminal"), challenge.methods.map { it.id })
            assertEquals("Authentication required", challenge.errorMessage)
            assertTrue(failures.isEmpty())
            assertNull(facade.sessionSnapshot.value)
        }

    @Test
    fun `successful authentication saves preference and retries creation on the chat connection`() =
        runTest(UnconfinedTestDispatcher()) {
            val manager = newManager(backgroundScope)
            val transport = ChatAuthTransport()
            transport.install(manager, backgroundScope)
            val targets = FakeLaunchableTargets()
            val facade = newFacade(RecordingSurface(), backgroundScope, manager, targets)
            facade.loadSession()

            var finished = false
            backgroundScope.launch {
                facade.authenticate("login")
                finished = true
            }
            awaitRealWork { finished && facade.sessionSnapshot.value != null }

            assertTrue(finished)
            assertEquals("login", targets.preferredMethod)
            assertEquals(listOf("login"), transport.authenticatedMethods)
            assertEquals(2, transport.creations)
            assertNull(facade.authentication.value)
            assertNotNull(facade.sessionSnapshot.value)
            assertEquals("srv/created-session", facade.liveChatId.value)
        }

    @Test
    fun `failed authentication retains the challenge and terminal selection never reaches the agent`() =
        runTest(UnconfinedTestDispatcher()) {
            val manager = newManager(backgroundScope)
            val transport = ChatAuthTransport().apply { authFailure = "Sign in declined" }
            transport.install(manager, backgroundScope)
            val facade = newFacade(RecordingSurface(), backgroundScope, manager)
            facade.loadSession()

            facade.authenticate("terminal")
            assertTrue(transport.authenticatedMethods.isEmpty())
            facade.authenticate("login")

            assertEquals("Sign in declined", facade.authentication.value?.errorMessage)
            assertEquals(false, facade.authentication.value?.isAuthenticating)
            assertEquals(1, transport.creations)
            assertNull(facade.sessionSnapshot.value)
        }

    @Test
    fun `clear on an unregistered facade abandons its pending chat manager`() =
        runTest {
            val surface = RecordingSurface()
            val facade = newFacade(surface, scope = backgroundScope)

            facade.clear()

            // The screen closed before the transport ever registered (failed
            // spawn or never-connected load), so the hub-owned pending manager
            // must be released — otherwise it leaks in the hub's pending list
            // and keeps the process-wide aggregates alive.
            assertEquals(1, surface.abandoned.size)
        }

    @Test
    fun `a gateway connect failure surfaces the gateway's own error text`() =
        runTest(UnconfinedTestDispatcher()) {
            val repo =
                FakeGatewayRepo().apply {
                    connectFailure = GatewayRequestException(502, "agent exited: boom", null)
                }
            val targets = FakeLaunchableTargets().apply { target = gatewayTarget() }
            val facade = newFacade(RecordingSurface(), backgroundScope, targets = targets, repo = repo)
            val failures = mutableListOf<String>()
            val collector = backgroundScope.launch { facade.loadFailed.collect { failures += it } }
            advanceUntilIdle()

            var loaded = false
            backgroundScope.launch {
                facade.loadSession()
                loaded = true
            }
            awaitRealWork { loaded }

            // The gateway's 502 body is the only thing that explains the failure;
            // a locally authored "Failed to reconnect to srv" hides it.
            assertEquals("agent exited: boom", failures.first())
            assertFalse(failures.any { it.contains("Failed to reconnect") })
            collector.cancel()
        }

    @Test
    fun `a rejected resume relaunches the chat's own session even when the agent cannot load`() =
        runTest(UnconfinedTestDispatcher()) {
            val repo =
                FakeGatewayRepo().apply {
                    connectFailure = GatewayRequestException(502, "agent exited: boom", null)
                }
            val targets = FakeLaunchableTargets().apply { target = gatewayTarget() }
            val manager = newManager(backgroundScope)
            val facade =
                AcpChatSessionFacade(
                    scope = backgroundScope,
                    connectionManager = manager,
                    repositories = LaunchRepositories(repo, FakeGatewaySources(), targets),
                    opening = ChatOpening(serverId = "srv", sessionId = "s1", cwd = "/work"),
                    hub = RecordingSurface(),
                    gatewayTurns = MutableStateFlow(emptyMap()),
                )
            val failures = mutableListOf<String>()
            val collector = backgroundScope.launch { facade.loadFailed.collect { failures += it } }
            advanceUntilIdle()

            manager.emitEvent(AcpManagerEvent.SessionResumeRejected)
            awaitRealWork { failures.isNotEmpty() }

            // A launch without the session id is a fresh runtime, i.e. another session in this chat.
            assertEquals(listOf("s1"), repo.attachedSessionIds)
            assertEquals("agent exited: boom", failures.first())
            collector.cancel()
        }

    @Test
    fun `a chat hung up for idleness reattaches its own session when asked to reopen`() =
        runTest(UnconfinedTestDispatcher()) {
            val repo =
                FakeGatewayRepo().apply {
                    connectFailure = GatewayRequestException(502, "agent exited: boom", null)
                }
            val targets = FakeLaunchableTargets().apply { target = gatewayTarget() }
            val manager = newManager(backgroundScope)
            val facade =
                AcpChatSessionFacade(
                    scope = backgroundScope,
                    connectionManager = manager,
                    repositories = LaunchRepositories(repo, FakeGatewaySources(), targets),
                    opening = ChatOpening(serverId = "srv", sessionId = "s1", cwd = "/work"),
                    hub = RecordingSurface(),
                    gatewayTurns = MutableStateFlow(emptyMap()),
                )
            val failures = mutableListOf<String>()
            backgroundScope.launch { facade.loadFailed.collect { failures += it } }

            manager.emitEvent(AcpManagerEvent.ReopenRequested)
            awaitRealWork { failures.isNotEmpty() }

            assertEquals(listOf("s1"), repo.attachedSessionIds)
            assertEquals("agent exited: boom", failures.first())
        }

    @Test
    fun `a new chat launches through the attach so its runtime's epoch is known`() =
        runTest(UnconfinedTestDispatcher()) {
            val repo = FakeGatewayRepo()
            val targets = FakeLaunchableTargets().apply { target = gatewayTarget() }
            val facade =
                AcpChatSessionFacade(
                    scope = backgroundScope,
                    connectionManager = newManager(backgroundScope),
                    repositories = LaunchRepositories(repo, FakeGatewaySources(), targets),
                    opening = ChatOpening(serverId = "srv", sessionId = NEW_SESSION_ARG, cwd = "/work"),
                    hub = RecordingSurface(),
                    gatewayTurns = MutableStateFlow(emptyMap()),
                )

            backgroundScope.launch { facade.loadSession() }
            awaitRealWork { repo.attachedSessionIds.isNotEmpty() }

            // The gateway's attach takes an empty id as a new chat, and only its reply carries an epoch.
            assertEquals(listOf(""), repo.attachedSessionIds)
        }

    @Test
    fun `a chat opened offline waits on the reconnect loop instead of failing`() =
        runTest(UnconfinedTestDispatcher()) {
            val repo = FakeGatewayRepo().apply { connectFailure = java.net.ConnectException("network unreachable") }
            val targets = FakeLaunchableTargets().apply { target = gatewayTarget() }
            val offline =
                AcpConnection(
                    network = AcpNetwork(testHttpClient, ConnectivityObserverStub(initialState = false)),
                    resumeAttachToken = { _, _ -> error("no gateway resume in this test") },
                    scope = backgroundScope,
                )
            val facade =
                newFacade(RecordingSurface(), backgroundScope, manager = offline, targets = targets, repo = repo)
            val failures = mutableListOf<String>()
            backgroundScope.launch { facade.loadFailed.collect { failures += it } }

            var loaded = false
            backgroundScope.launch {
                facade.loadSession()
                loaded = true
            }
            awaitRealWork { loaded }

            assertEquals(emptyList<String>(), failures)
            assertTrue("the open waits for the network", offline.reconnectPending.value)
        }

    @Test
    fun `a chat on this phone's gateway is reopened while the phone is offline`() =
        runTest(UnconfinedTestDispatcher()) {
            val repo = FakeGatewayRepo().apply { connectFailure = java.net.ConnectException("still starting") }
            val target = gatewayTarget()
            val targets =
                FakeLaunchableTargets().apply {
                    this.target = target.copy(gatewaySource = target.gatewaySource.copy(host = "porthole.invalid:5788"))
                }
            val offline =
                AcpConnection(
                    network = AcpNetwork(testHttpClient, ConnectivityObserverStub(initialState = false)),
                    resumeAttachToken = { _, _ -> error("no gateway resume in this test") },
                    scope = backgroundScope,
                )
            val facade =
                newFacade(RecordingSurface(), backgroundScope, manager = offline, targets = targets, repo = repo)

            backgroundScope.launch { facade.loadSession() }

            awaitRealWork {
                // Past the first backoff, which advanceUntilIdle skips in the background scope.
                advanceTimeBy(2_000)
                repo.connectCalls > 1
            }
            assertTrue("the open was not tried again", repo.connectCalls > 1)
        }

    @Test
    fun `a second facade joins the connection the first one relaunched after a rejected resume`() =
        runTest(UnconfinedTestDispatcher()) {
            val repo = FakeGatewayRepo()
            val targets = FakeLaunchableTargets().apply { target = gatewayTarget() }
            val manager = newManager(backgroundScope)
            val facade =
                AcpChatSessionFacade(
                    scope = backgroundScope,
                    connectionManager = manager,
                    repositories = LaunchRepositories(repo, FakeGatewaySources(), targets),
                    opening = ChatOpening(serverId = "srv", sessionId = "s1", cwd = "/work"),
                    hub = RecordingSurface(),
                    gatewayTurns = MutableStateFlow(emptyMap()),
                )

            // The first facade holds the connection while it relaunches it.
            manager.openMutex.lock()
            manager.emitEvent(AcpManagerEvent.SessionResumeRejected)
            ChatAuthTransport().apply { loadable = true }.install(manager, backgroundScope)
            manager.openMutex.unlock()
            awaitRealWork { facade.sessionSnapshot.value != null }

            assertNotNull("the chat is attached again", facade.sessionSnapshot.value)
            assertEquals("a second launch would cut the first one's turn", emptyList<String>(), repo.attachedSessionIds)
        }

    @Test
    fun `a chat waiting for the network still opens after another facade took over the retry`() =
        runTest(UnconfinedTestDispatcher()) {
            val online = MutableStateFlow(false)
            val repo = FakeGatewayRepo().apply { connectFailure = java.net.ConnectException("network unreachable") }
            val targets = FakeLaunchableTargets().apply { target = gatewayTarget() }
            val network =
                AcpNetwork(
                    testHttpClient,
                    object : ConnectivityObserver {
                        override val isConnected: Flow<Boolean> = online
                    },
                )
            val manager =
                AcpConnection(
                    network = network,
                    resumeAttachToken = { _, _ -> error("no gateway resume in this test") },
                    scope = backgroundScope,
                )
            val screen = newFacade(RecordingSurface(), backgroundScope, manager, targets, repo)
            val replyScope = CoroutineScope(backgroundScope.coroutineContext + Job())
            val reply = newFacade(RecordingSurface(), replyScope, manager, targets, repo)
            var opened = false
            backgroundScope.launch {
                screen.loadSession()
                reply.loadSession()
                opened = true
            }
            awaitRealWork { opened }
            reply.clear()
            replyScope.cancel()
            val failedOpens = repo.connectCalls

            online.value = true
            awaitRealWork {
                // Past the first backoff, which advanceUntilIdle skips in the background scope.
                advanceTimeBy(2_000)
                repo.connectCalls > failedOpens
            }
            assertTrue("the screen's open was lost with the reply's", repo.connectCalls > failedOpens)
        }
}

/**
 * Lets the real-dispatcher work a facade path started (the gateway call hops to
 * [kotlinx.coroutines.Dispatchers.IO]) finish, then pumps the test scheduler so the
 * collectors observing it run. Virtual time alone would return before that work lands.
 */
@OptIn(ExperimentalCoroutinesApi::class)
private fun kotlinx.coroutines.test.TestScope.awaitRealWork(done: () -> Boolean) {
    val deadline = System.currentTimeMillis() + REAL_WORK_TIMEOUT_MS
    while (!done() && System.currentTimeMillis() < deadline) {
        Thread.sleep(REAL_WORK_POLL_MS)
        advanceUntilIdle()
    }
}

private const val REAL_WORK_TIMEOUT_MS = 10_000L
private const val REAL_WORK_POLL_MS = 2L

/**
 * Drives the connection's event stream the way the transport does when the gateway
 * rejects a resume. Unit tests cannot run a real ACP server, so this emits on the same
 * private flow the transport uses — observers cannot tell the difference.
 */
private fun AcpConnection.emitEvent(event: AcpManagerEvent) {
    val eventsField = AcpConnection::class.java.getDeclaredField("_events")
    eventsField.isAccessible = true
    @Suppress("UNCHECKED_CAST")
    val events = eventsField.get(this) as MutableSharedFlow<AcpManagerEvent>
    events.tryEmit(event)
}
