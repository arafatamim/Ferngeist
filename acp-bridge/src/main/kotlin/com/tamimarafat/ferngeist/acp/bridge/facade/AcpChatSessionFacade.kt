package com.tamimarafat.ferngeist.acp.bridge.facade

import com.agentclientprotocol.model.AgentCapabilities
import com.agentclientprotocol.model.ToolCallContent
import com.tamimarafat.ferngeist.acp.bridge.catalog.turns.activeTurnStatuses
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpAuthChallenge
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpConnection
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpConnectionConfig
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpConnectionState
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpInitializeResult
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpManagerEvent
import com.tamimarafat.ferngeist.acp.bridge.connection.formatAcpErrorMessage
import com.tamimarafat.ferngeist.acp.bridge.connection.gateway.LaunchRepositories
import com.tamimarafat.ferngeist.acp.bridge.connection.gateway.buildGatewayLaunchContext
import com.tamimarafat.ferngeist.acp.bridge.connection.gateway.workspaceConnection
import com.tamimarafat.ferngeist.acp.bridge.connection.toConnectionConfig
import com.tamimarafat.ferngeist.acp.bridge.facade.auth.ChatAuthentication
import com.tamimarafat.ferngeist.acp.bridge.hub.ChatConnectionSurface
import com.tamimarafat.ferngeist.acp.bridge.hub.ChatRegistration
import com.tamimarafat.ferngeist.acp.bridge.session.SessionConfigCategory
import com.tamimarafat.ferngeist.acp.bridge.session.SessionConfigValue
import com.tamimarafat.ferngeist.acp.bridge.session.SessionPort
import com.tamimarafat.ferngeist.core.model.ChatAgentCapabilities
import com.tamimarafat.ferngeist.core.model.ChatAudioData
import com.tamimarafat.ferngeist.core.model.ChatChangedFile
import com.tamimarafat.ferngeist.core.model.ChatConfigValue
import com.tamimarafat.ferngeist.core.model.ChatConnectionDiagnostics
import com.tamimarafat.ferngeist.core.model.ChatConnectionState
import com.tamimarafat.ferngeist.core.model.ChatFileContents
import com.tamimarafat.ferngeist.core.model.ChatFileData
import com.tamimarafat.ferngeist.core.model.ChatGitLogPage
import com.tamimarafat.ferngeist.core.model.ChatGitRefs
import com.tamimarafat.ferngeist.core.model.ChatGitStatus
import com.tamimarafat.ferngeist.core.model.ChatImageData
import com.tamimarafat.ferngeist.core.model.ChatOperationError
import com.tamimarafat.ferngeist.core.model.ChatPromptResourceLink
import com.tamimarafat.ferngeist.core.model.ChatSessionFacade
import com.tamimarafat.ferngeist.core.model.ChatSessionSnapshot
import com.tamimarafat.ferngeist.core.model.ChatWorktree
import com.tamimarafat.ferngeist.core.model.GatewayWorkspaceConnection
import com.tamimarafat.ferngeist.core.model.LaunchableTarget
import com.tamimarafat.ferngeist.core.model.NEW_SESSION_ARG
import com.tamimarafat.ferngeist.core.model.PromptExtras
import com.tamimarafat.ferngeist.core.model.ReplayProgress
import com.tamimarafat.ferngeist.core.model.SteerOutcome
import com.tamimarafat.ferngeist.core.model.TurnActivity
import com.tamimarafat.ferngeist.core.model.artifact.ChatArtifactReader
import com.tamimarafat.ferngeist.core.model.chatIdFor
import com.tamimarafat.ferngeist.core.model.isLocalGatewayHost
import com.tamimarafat.ferngeist.gateway.GatewayCredentialExpiredException
import com.tamimarafat.ferngeist.gateway.forgetRefusedGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/** The session a chat opens with: which server and session, and where it runs. */
data class ChatOpening(
    val serverId: String,
    val sessionId: String,
    val cwd: String,
)

/**
 * ACP implementation of [ChatSessionFacade].
 *
 * Owns the session lifecycle: connection, initialization, bridge attachment,
 * and user action dispatch. Session recovery belongs to the gateway and the
 * transport: the connection layer reconnects (`resume` -> attach ->
 * `session/load`) and the gateway restores the agent; this facade only starts a
 * fresh connect when the gateway says the session is gone.
 *
 * ponytail: hub integration helpers live here until the facade splits;
 * splitting now would scatter five one-call methods.
 */
@Suppress("TooManyFunctions")
class AcpChatSessionFacade(
    private val scope: CoroutineScope,
    private val connectionManager: AcpConnection,
    private val repositories: LaunchRepositories,
    private val opening: ChatOpening,
    private val hub: ChatConnectionSurface,
    /** The gateways' own turn status by chat id, without this app's runtimes; see [mapSnapshot]. */
    private val gatewayTurns: StateFlow<Map<String, TurnActivity>>,
) : ChatSessionFacade {
    private val serverId: String = opening.serverId
    private val initialSessionId: String = opening.sessionId
    private val cwd: String = opening.cwd

    private val workspace =
        GatewayWorkspaceReader(
            gatewayRepository = repositories.gatewayRepository,
            workspaceConnection = { _gatewayWorkspaceConnection.value },
            liveSessionId = ::liveSessionIdOrNull,
            cwd = cwd,
        )

    // ---- Connection state mirroring ----
    private val _connectionState =
        MutableStateFlow<ChatConnectionState>(ChatConnectionState.Disconnected)
    override val connectionState: StateFlow<ChatConnectionState> = _connectionState.asStateFlow()

    private val _diagnostics =
        MutableStateFlow(ChatConnectionDiagnostics())
    override val diagnostics: StateFlow<ChatConnectionDiagnostics> = _diagnostics.asStateFlow()

    // ---- Session state ----
    private val _sessionSnapshot = MutableStateFlow<ChatSessionSnapshot?>(null)
    override val sessionSnapshot: StateFlow<ChatSessionSnapshot?> = _sessionSnapshot.asStateFlow()

    // Paint cache: the chat's runtime in the hub, restored from what it saved before the process
    // died. A cached paint is history, never live state: a stale streaming flag is cleared, while a
    // turn the process died in stays unresolved until the attach settles it. The live bridge
    // republishes its true snapshot on reattach, so a real in-flight turn re-arms it at once, while
    // a turn whose owner died can never strand the UI on STOP.
    override suspend fun cachedSnapshot(): ChatSessionSnapshot? =
        hub.lastSnapshot(serverId, initialSessionId)?.let { saved ->
            mapSnapshot(saved, gatewayTurns.value.turnActive(initialSessionId)).let { paint ->
                paint.copy(
                    isStreaming = false,
                    messages = paint.messages.map { if (it.isStreaming) it.copy(isStreaming = false) else it },
                )
            }
        }

    private fun Map<String, TurnActivity>.turnActive(sessionId: String): Boolean =
        this[chatIdFor(serverId, sessionId)]?.status in activeTurnStatuses

    private val _agentCapabilities =
        MutableStateFlow(ChatAgentCapabilities())
    override val agentCapabilities: StateFlow<ChatAgentCapabilities> = _agentCapabilities.asStateFlow()

    // ---- Gateway workspace ----
    private val _gatewayWorkspaceConnection = MutableStateFlow<GatewayWorkspaceConnection?>(null)
    override val gatewayWorkspaceConnection: StateFlow<GatewayWorkspaceConnection?> =
        _gatewayWorkspaceConnection.asStateFlow()

    // ---- Hub tracking ----
    private val _liveChatId = MutableStateFlow<String?>(null)
    override val liveChatId: StateFlow<String?> = _liveChatId.asStateFlow()
    private val _replayProgress = MutableStateFlow<ReplayProgress?>(null)
    override val replayProgress: StateFlow<ReplayProgress?> = _replayProgress.asStateFlow()
    private var resolvedAgentId: String? = null

    /** The update numbering of the agent process the last launch attached to; see SessionGateway.attachSession. */
    private var launchEpoch: String? = null

    // ---- Events (one-shot) ----
    // SharedFlow is used for one-off signals so repeated emissions are not lost.
    private val _loadFailed = MutableSharedFlow<String>(extraBufferCapacity = 1)
    override val loadFailed: SharedFlow<String> = _loadFailed

    private val _operationError = MutableSharedFlow<ChatOperationError>(extraBufferCapacity = 1)
    override val operationError: SharedFlow<ChatOperationError> = _operationError

    private val _sessionReady = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val sessionReady: SharedFlow<Unit> = _sessionReady

    // ---- Internal state ----
    private var activeSessionId: String = initialSessionId
    private var sessionBridge: SessionPort? = null
    private var bridgeObserverJobs: List<Job> = emptyList()
    private var pendingModelSelectionId: String? = null
    private var currentAcpCapabilities: AgentCapabilities? = null
    private val bridgeOperationMutex = connectionManager.openMutex
    private val chatAuthentication =
        ChatAuthentication(connectionManager, repositories, serverId)
    override val authentication = chatAuthentication.request
    override val agentInstallProgress = repositories.gatewayRepository.agentInstallations.map { it[serverId] }

    // Times the steps of the open in flight; null outside one. Only touched under
    // bridgeOperationMutex, so it needs no further synchronization.
    private var openTimer: OpenStepTimer? = null

    // The last connect failed only because the agent was unreachable; reset by each
    // ensureConnectedAndInitialized, so loadSessionLocked reads it straight after its own call.
    private var reopenWhenOnline = false

    /** An open this chat could not run because the agent was unreachable; see [openOnceReachable]. */
    private var waitingOpen: (suspend () -> Unit)? = null

    /** The target's gateway is on this phone, so reaching it takes no network. */
    private var targetRunsHere = false

    private val sessionLoadCoordinator by lazy {
        SessionLoadCoordinator(
            connectionManager = connectionManager,
            opening = opening,
            currentCapabilitiesProvider = { currentAcpCapabilities ?: connectionManager.agentCapabilities.value },
            onAttachBridge = ::attachSessionBridge,
            onSessionReady = { _sessionReady.emit(Unit) },
            onReplayProgress = { _replayProgress.value = it },
        )
    }

    private val sessionModelUpdated = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val modelUpdated: SharedFlow<Unit> = sessionModelUpdated

    init {
        scope.launch {
            connectionManager.connectionState.collect { state ->
                _connectionState.value = mapConnectionState(state)
                // The hub publishes `connected` snapshots taken at register/
                // focus time; re-read the live lambdas so dots tracking
                // liveChats stay truthful across drops and reconnects.
                hub.refresh()
                if (state is AcpConnectionState.Connected) runWaitingOpen()
            }
        }
        scope.launch {
            connectionManager.diagnostics.collect { diag ->
                _diagnostics.value = mapDiagnostics(diag)
            }
        }
        scope.launch {
            connectionManager.events.collect { event ->
                when (event) {
                    is AcpManagerEvent.SessionResumeRejected -> reconnectAfterRejectedResume()
                    is AcpManagerEvent.ReopenRequested -> reopenAfterIdle()
                    is AcpManagerEvent.OpenRetryDue -> runWaitingOpen()
                    else -> Unit
                }
            }
        }
    }

    /**
     * Runs [open] once the agent can be reached. A chat sharing this connection may take over the
     * retry or connect first, so each facade keeps its own open and runs it on either.
     */
    private fun openOnceReachable(open: suspend () -> Unit) {
        waitingOpen = open
        connectionManager.retryWhenOnline(needsNetwork = !targetRunsHere)
    }

    private fun runWaitingOpen() {
        val open = waitingOpen ?: return
        waitingOpen = null
        scope.launch { open() }
    }

    /** Reattaches the chat's own session, keeping what is painted; offline, it waits for the network. */
    private suspend fun reopenAfterIdle() {
        bridgeOperationMutex.withLock {
            if (activeSessionId == NEW_SESSION_ARG) return
            if (!ensureConnectedAndInitialized()) {
                if (reopenWhenOnline) openOnceReachable { reopenAfterIdle() }
                return
            }
            reattach()
        }
    }

    /** Attaches this chat's session on the connection that is already up. */
    private suspend fun reattach() {
        publishCapabilities()
        report(sessionLoadCoordinator.run(sessionId = activeSessionId, announceReady = false, epoch = launchEpoch))
    }

    // ---- Public API ----

    /**
     * Loads an existing session, or mints a new one for the create-on-arrival route.
     *
     * The load flow:
     * 1. Ensures the transport is connected and initialised.
     * 2. Tries [AcpConnection.sessions] for an already-open bridge.
     * 3. If the agent advertises `session/load`, calls
     *    [com.tamimarafat.ferngeist.acp.bridge.connection.SessionGateway.attachSession]
     *    which fails once the load stalls.
     *
     * A failure is reported as-is: the gateway owns session recovery, so there is
     * no fresh-session fallback here.
     */
    override suspend fun loadSession() = loadSessionInternal(quiet = false)

    override suspend fun loadSessionQuietly() = loadSessionInternal(quiet = true)

    override suspend fun authenticate(methodId: String) {
        bridgeOperationMutex.withLock {
            if (chatAuthentication.authenticate(methodId)) loadSessionLocked(quiet = false)
        }
    }

    override fun dismissAuthentication() {
        chatAuthentication.dismiss()
    }

    /**
     * Shared load implementation. [quiet] suppresses the ready announcement so a
     * screen that already painted its cached snapshot never flashes loading UI.
     */
    private suspend fun loadSessionInternal(quiet: Boolean) {
        bridgeOperationMutex.withLock {
            waitingOpen = null
            val timer = OpenStepTimer().also { openTimer = it }
            try {
                loadSessionLocked(quiet)
            } finally {
                openTimer = null
                connectionManager.recordTiming("open", timer.report(sessionId = initialSessionId))
            }
        }
    }

    private suspend fun loadSessionLocked(quiet: Boolean) {
        if (!ensureConnectedAndInitialized()) {
            // The one reopen trigger: the loop reruns this open once the device is back online.
            if (reopenWhenOnline) {
                openOnceReachable { loadSessionInternal(quiet = false) }
            } else if (authentication.value == null) {
                _loadFailed.emit(connectionFailure("Disconnected. Reconnect to refresh this session."))
            }
            return
        }

        publishCapabilities()

        if (activeSessionId == NEW_SESSION_ARG) {
            // Create-on-arrival: the session list no longer pre-creates on its
            // browser transport; this chat's own connection mints the session.
            createAndAttachSession()
            return
        }

        val outcome =
            sessionLoadCoordinator.run(sessionId = activeSessionId, announceReady = !quiet, epoch = launchEpoch)
        openTimer?.mark(if (outcome is SessionLoadOutcome.Attached) "load" else "loadFailed")
        report(outcome, quiet)
    }

    override suspend fun fetchSessionTitle(): String? =
        hub.resolveSessionTitle(
            serverId = serverId,
            sessionId = activeSessionId,
            cwd = cwd.takeIf { it.isNotBlank() },
        )

    override suspend fun tryRestoreWarmSession(): Boolean =
        bridgeOperationMutex.withLock {
            if (!connectionManager.isConnected) return@withLock false
            val bridge =
                connectionManager.sessions.getSession(activeSessionId)
                    ?: connectionManager.sessions.getSession(initialSessionId)
                    ?: return@withLock false
            // Hot cache hit: reuse hydrated bridge without reconnect or transcript wipe.
            attachSessionBridge(bridge)
            // Restore workspace link so diff/status works after reattach.
            restoreGatewayWorkspaceConnection()
            publishCapabilities()
            true
        }

    /**
     * No-op: the connection layer owns reconnect (`resume` -> attach ->
     * `session/load`) and the gateway owns session recovery, so a connection-state
     * change needs no bridge action here. The mapped [connectionState] flow already
     * drives the UI, and the bridge a chat holds stays valid across a transport
     * reset. Kept because [ChatSessionFacade] declares it.
     */
    override fun onConnectionStateChanged(connectionState: ChatConnectionState) {
        // No-op: see the KDoc.
    }

    /**
     * Ensures the transport is connected so queued prompts can drain. A fresh
     * connect is the only path: the gateway launches a fresh runtime and
     * mints the session, and the session attach follows from [ensureSessionReadyForSend].
     */
    override suspend fun loadOlderHistory(): Boolean {
        val bridge = sessionBridge ?: return false
        return connectionManager.sessions.loadOlderHistory(bridge.sessionId)
    }

    /** Surfaces a failed load. A dropped one runs again once a new socket is up. */
    private suspend fun report(
        outcome: SessionLoadOutcome,
        quiet: Boolean = false,
    ) {
        when (outcome) {
            is SessionLoadOutcome.Failed -> {
                _loadFailed.emit(outcome.message)
            }

            is SessionLoadOutcome.Dropped -> {
                scope.launch {
                    connectionManager.connectionState.first {
                        it is AcpConnectionState.Connected && connectionManager.sdkClient !== outcome.client
                    }
                    loadSessionInternal(quiet)
                }
            }

            SessionLoadOutcome.Attached -> {}
        }
    }

    override suspend fun reconnect() {
        bridgeOperationMutex.withLock {
            ensureConnectedAndInitialized()
        }
    }

    override suspend fun fetchGitStatus(compare: String?): ChatGitStatus? = workspace.fetchGitStatus(compare)

    override suspend fun fetchWorktree(): ChatWorktree? = workspace.fetchWorktree()

    override suspend fun fetchGitDiff(
        path: String,
        commit: String?,
        oldPath: String?,
        compare: String?,
    ): List<ToolCallContent.Diff>? = workspace.fetchGitDiff(path, commit, oldPath, compare)

    override suspend fun fetchGitLog(
        head: String?,
        skip: Int,
    ): ChatGitLogPage? = workspace.fetchGitLog(head, skip)

    override suspend fun fetchGitRefs(): ChatGitRefs? = workspace.fetchGitRefs()

    override suspend fun fetchGitCommitFiles(sha: String): List<ChatChangedFile>? = workspace.fetchGitCommitFiles(sha)

    override suspend fun fetchFile(path: String): ChatFileContents? = workspace.fetchFile(path)

    override suspend fun fetchFileList(): List<String>? = workspace.fetchFileList()

    override fun artifactReader(): ChatArtifactReader? = workspace.artifactReader()

    /**
     * The real ACP session this chat shows, or null while a create-on-arrival chat still
     * holds the `__new__` sentinel (see [NEW_SESSION_ARG]).
     */
    private fun liveSessionIdOrNull(): String? = activeSessionId.takeIf { it != NEW_SESSION_ARG }

    /**
     * Sends a user message through the active bridge.
     *
     * If no bridge is attached yet, attempts a late-bound session load/create.
     * Image support is gated on the agent's capability advertisement.
     *
     * @return true when the payload was dispatched to a live session;
     *         false when no bridge is available or the payload is unsupported.
     */
    @Suppress("TooGenericExceptionCaught")
    override suspend fun sendMessage(
        text: String,
        images: List<ChatImageData>,
        files: List<ChatFileData>,
        clientId: String,
        extras: PromptExtras,
    ): Boolean {
        val bridge =
            if (!hasPromptContent(text, images, files, extras.audios, extras.resourceLinks)) {
                null
            } else {
                ensureSessionReadyForSend()
            }
        if (bridge == null) {
            if (authentication.value == null) {
                _operationError.emit(
                    ChatOperationError(connectionFailure("Session is not ready. Please retry in a moment."), false),
                )
            }
            return false
        }
        val rejection = sendCapabilityRejection(connectionManager.agentCapabilities.value, images, extras.audios, files)
        if (rejection != null) {
            _operationError.emit(ChatOperationError(rejection, false))
            return false
        }

        try {
            bridge.sendPrompt(text, images, files, clientId, extras)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // Broad catch: a send can fail on any transport/protocol error and must
            // surface as an operation error rather than crash the sending coroutine.
            _operationError.emit(ChatOperationError(userFacingSendError(error), true))
            return false
        }
        return true
    }

    // Silent on failure by design: a prompt that is not taken goes out as a normal send,
    // which reports its own errors, and an unconfirmed one shows as failed in the queue.
    override suspend fun steerMessage(
        text: String,
        images: List<ChatImageData>,
        files: List<ChatFileData>,
        clientId: String,
        extras: PromptExtras,
    ): SteerOutcome = sessionBridge?.steer(text, images, files, clientId, extras) ?: SteerOutcome.NOT_CONSUMED

    /** Cancels the current streaming turn; true once `session/cancel` went out. */
    override suspend fun cancelStreaming(): Boolean {
        val sent = sessionBridge?.let { bridge -> runCatching { bridge.cancel() } }
        when {
            sent == null || sent.getOrNull() == false -> {
                _operationError.emit(ChatOperationError("Session is not ready. Please retry in a moment.", false))
            }

            sent.isFailure -> {
                _operationError.emit(ChatOperationError("Failed to cancel the current turn", false))
            }
        }
        return sent?.getOrNull() == true
    }

    /**
     * Updates a session config option by mapping the chat-domain value back
     * to an ACP [SessionConfigValue] before dispatching through the bridge.
     *
     * Tracks pending model selections so the UI can show a confirmation toast
     * only when the server confirms the user's chosen model ID.
     */
    override suspend fun setConfigOption(
        optionId: String,
        value: ChatConfigValue,
    ) {
        val bridge = sessionBridge
        if (bridge == null) {
            _operationError.emit(
                ChatOperationError("Session is not ready. Please retry in a moment.", false),
            )
            return
        }
        val option =
            bridge.snapshot.value.configOptions
                .firstOrNull { it.id == optionId }
        val selectedModelId =
            if (option?.category is SessionConfigCategory.Model) {
                (value as? ChatConfigValue.StringValue)?.value
            } else {
                null
            }
        if (!selectedModelId.isNullOrBlank()) {
            // Track the pending model selection so we can show a "Model updated" toast
            // only when the confirmation matches the user's selection.
            pendingModelSelectionId = selectedModelId
        }
        runCatching { bridge.setConfigOption(optionId, toAcpConfigValue(value)) }
            .onFailure { error ->
                _operationError.emit(ChatOperationError("Failed to update configuration", false))
            }
    }

    /** Forwards a permission grant to the active bridge. */
    override suspend fun grantPermission(
        toolCallId: String,
        optionId: String,
    ) {
        runCatching { sessionBridge?.grantPermission(toolCallId, optionId) }
            .onFailure { error ->
                _operationError.emit(ChatOperationError("Failed to grant permission", false))
            }
    }

    /** Forwards a permission denial to the active bridge. */
    override suspend fun denyPermission(toolCallId: String) {
        runCatching { sessionBridge?.denyPermission(toolCallId) }
            .onFailure { error ->
                _operationError.emit(ChatOperationError("Failed to deny permission", false))
            }
    }

    /** Forwards an elicitation submit to the active bridge. */
    override suspend fun submitElicitation(
        key: String,
        values: Map<String, com.tamimarafat.ferngeist.core.model.ChatElicitationValue>,
    ) {
        runCatching { sessionBridge?.submitElicitation(key, values) }
            .onFailure {
                _operationError.emit(ChatOperationError("Failed to submit elicitation", false))
            }
    }

    /** Forwards an elicitation decline to the active bridge. */
    override suspend fun declineElicitation(key: String) {
        runCatching { sessionBridge?.declineElicitation(key) }
            .onFailure {
                _operationError.emit(ChatOperationError("Failed to decline elicitation", false))
            }
    }

    /** Forwards an elicitation cancel to the active bridge. */
    override suspend fun cancelElicitation(key: String) {
        runCatching { sessionBridge?.cancelElicitation(key) }
            .onFailure {
                _operationError.emit(ChatOperationError("Failed to dismiss elicitation", false))
            }
    }

    /** Tears down bridge observers and invalidates the active bridge. */
    override fun clear() {
        invalidateActiveBridge()
        waitingOpen = null
        _gatewayWorkspaceConnection.value = null
        if (_liveChatId.value == null) {
            hub.abandon(connectionManager)
        }
    }

    // ---- Internal ----

    /**
     * The server's own reason a connect, initialize or session/new just failed, which those
     * calls report only as a boolean/null (the cause lands in the transport state or
     * diagnostics). [fallback] when none was recorded.
     */
    private fun connectionFailure(fallback: String): String {
        val state = connectionManager.connectionState.value
        if (state is AcpConnectionState.Failed) return formatAcpErrorMessage(state.error, fallback)
        return connectionManager.diagnostics.value.recentErrors
            .lastOrNull { it.source == "initialize" || it.source == "session/new" }
            ?.message ?: fallback
    }

    /**
     * Ensures the transport is connected and initialised.
     * Returns false on connection failure or after publishing an authentication challenge.
     */
    private suspend fun ensureConnectedAndInitialized(): Boolean {
        reopenWhenOnline = false
        if (connectionManager.isConnected) {
            // Already connected — restore the gateway workspace connection from the live
            // config so the diff indicator works when resuming into an open session.
            restoreGatewayWorkspaceConnection()
            publishCapabilities()
            registerConnectingWithHub()
            openTimer?.mark("alreadyConnected")
            return true
        }
        val server = repositories.launchableTargetRepository.getTarget(serverId) ?: return false
        targetRunsHere = server is LaunchableTarget.GatewayAgent && isLocalGatewayHost(server.gatewaySource.host)
        val connected = connectForTarget(server) ?: return false
        openTimer?.mark("websocket")
        val initialized = connected && initializeSession() != null
        openTimer?.mark("initialize")
        if (initialized) registerConnectingWithHub()
        return initialized
    }

    /**
     * Points the diff/status indicator at the live gateway runtime, when the transport
     * is on one. A manual connection has no workspace to read.
     */
    private fun restoreGatewayWorkspaceConnection() {
        val gateway = connectionManager.currentConnectionConfig() as? AcpConnectionConfig.Gateway ?: return
        _gatewayWorkspaceConnection.value = gateway.workspaceConnection
    }

    /**
     * Tracks this chat's connection in the hub under [sessionId]; assigns the returned
     * chat id to [_liveChatId]. Streaming is read through the manager, not a captured
     * bridge: it must stay true for a chat whose screen closed mid-turn, and it must
     * not be pinned to `false` by a re-registration while a turn runs.
     */
    private fun registerHubEntry(sessionId: String) {
        val gatewayConfig = connectionManager.currentConnectionConfig() as? AcpConnectionConfig.Gateway
        _liveChatId.value =
            hub.register(
                serverId = serverId,
                sessionId = sessionId,
                registration =
                    ChatRegistration(
                        gatewaySessionId = gatewayConfig?.resume?.sessionId,
                        gatewaySourceId = gatewayConfig?.sourceId.orEmpty(),
                        agentId = resolvedAgentId.orEmpty(),
                        cwd = cwd,
                        isConnected = { connectionManager.isConnected },
                        isStreaming = {
                            connectionManager
                                .sessions
                                .getSession(activeSessionId)
                                ?.snapshot
                                ?.value
                                ?.isStreaming == true
                        },
                        manager = connectionManager,
                        snapshot = connectionManager.sessions.getSession(sessionId)?.snapshot,
                    ),
            )
    }

    /**
     * Makes this chat warm-visible in the hub as soon as its transport is up,
     * before any bridge attaches. Register is idempotent per chatId, so the
     * later [registerHubEntry] attach call only refreshes focus.
     *
     * Create-on-arrival chats are skipped: the `__new__` sentinel is not a real
     * session id, so registering it would count a transient ghost toward the hot
     * cap. Their only counting registration is the real-id entry once a bridge
     * attaches.
     */
    private fun registerConnectingWithHub() {
        if (initialSessionId == NEW_SESSION_ARG) return
        registerHubEntry(sessionId = activeSessionId)
    }

    /**
     * Runs the transport initialisation handshake. Returns the agent capabilities
     * on success, or null after publishing an authentication challenge.
     */
    private suspend fun initializeSession(): AgentCapabilities? =
        when (val result = connectionManager.initialize()) {
            is AcpInitializeResult.Ready -> {
                currentAcpCapabilities = result.agentCapabilities
                _agentCapabilities.value = mapCapabilities(result.agentCapabilities)
                result.agentCapabilities
            }

            is AcpInitializeResult.AuthenticationRequired -> {
                chatAuthentication.show(
                    AcpAuthChallenge(
                        result.agentInfo,
                        result.authMethods,
                        result.authErrorMessage ?: "Authentication required",
                    ),
                )
                null
            }

            null -> {
                null
            }
        }

    /** Connects to the target's transport. Returns null when no config could be built. */
    private suspend fun connectForTarget(server: LaunchableTarget): Boolean? {
        val config =
            when (server) {
                is LaunchableTarget.GatewayAgent -> buildGatewayConnectionConfig(server) ?: return null
                is LaunchableTarget.Manual -> server.toConnectionConfig()
            }
        // A socket that cannot open is retried by the open itself; see loadSessionLocked.
        return connectionManager.connect(config).also { reopenWhenOnline = !it }
    }

    /**
     * Builds a connection config for a gateway-backed agent by connecting it on
     * the gateway: one call launches a fresh runtime and mints the session,
     * so the app neither picks a runtime nor retries a launch.
     */
    private suspend fun buildGatewayConnectionConfig(target: LaunchableTarget.GatewayAgent): AcpConnectionConfig? {
        val gatewaySource = target.gatewaySource
        if (gatewaySource.gatewayCredential.isBlank()) {
            _loadFailed.emit("Gateway is not paired for ${target.name}.")
            return null
        }
        // A chat whose agent survived the app reattaches to the gateway session still running it. A new
        // chat attaches too, under an empty id, so it learns the epoch its first turn can catch up in.
        val context =
            buildGatewayLaunchContext(
                repositories.runtimeLauncher,
                target,
                hub.trackedSessionIds(),
                acpSessionId = activeSessionId.takeUnless { it == NEW_SESSION_ARG }.orEmpty(),
            )
        openTimer?.mark("launch")
        return context.fold(
            onSuccess = { launch ->
                resolvedAgentId = target.binding.agentId
                // A new agent process brings a new epoch, which no saved cursor matches, so the
                // attach loads.
                launchEpoch = launch.epoch
                _gatewayWorkspaceConnection.value = launch.workspaceConnection
                launch.config
            },
            onFailure = { error ->
                when (error) {
                    is GatewayCredentialExpiredException -> {
                        // The stored credential is dead (expired past the gateway's grace
                        // window). Clear it and surface the pairing flow instead of failing
                        // opaquely on every reconnect.
                        repositories.gatewaySourceRepository.forgetRefusedGateway(gatewaySource.id)
                        _loadFailed.emit(
                            "Gateway credential expired for ${target.name}. Please pair this gateway again.",
                        )
                    }

                    // Unreachable, not refused: the chat waits for the network instead of failing.
                    is IOException -> {
                        reopenWhenOnline = true
                    }

                    else -> {
                        // The gateway's own words: a 502 carries the agent's exit error,
                        // which is the only thing that explains why it did not come up.
                        _loadFailed.emit(error.message ?: "Failed to connect to ${target.name}.")
                    }
                }
                null
            },
        )
    }

    /**
     * The connection layer's reconnect found the gateway session gone (the gateway
     * restarted, or the runtime failed): the gateway is the only recoverer, so the
     * app's only path is a fresh connect for the chat's own session, attached the same
     * way a launch does. A chat never moves onto another session: an agent that cannot
     * attach it again fails the load instead (see [SessionLoadCoordinator]).
     */
    private suspend fun reconnectAfterRejectedResume() {
        bridgeOperationMutex.withLock {
            // Another facade of this chat already relaunched the connection: connecting again would
            // end the turn it may have started.
            if (connectionManager.isConnected && activeSessionId != NEW_SESSION_ARG) {
                val _ = ensureConnectedAndInitialized()
                reattach()
                return
            }
            val target =
                repositories.launchableTargetRepository.getTarget(serverId) as? LaunchableTarget.GatewayAgent ?: return
            val chatSession = activeSessionId.takeIf { it != NEW_SESSION_ARG }
            val context =
                buildGatewayLaunchContext(repositories.runtimeLauncher, target, hub.trackedSessionIds(), chatSession)
                    .getOrElse { error ->
                        // The gateway's own words: a 502 carries the agent's exit error.
                        _loadFailed.emit(error.message ?: "Failed to connect to ${target.name}.")
                        return
                    }
            resolvedAgentId = target.binding.agentId
            _gatewayWorkspaceConnection.value = context.workspaceConnection
            if (!connectionManager.connect(context.config) || initializeSession() == null) {
                _loadFailed.emit("Failed to connect to ${target.name}.")
                return
            }
            publishCapabilities()
            if (chatSession == null) {
                // Still creating on arrival: the session this chat asked for was never minted.
                createAndAttachSession()
            } else {
                report(sessionLoadCoordinator.run(sessionId = chatSession, epoch = context.epoch))
            }
        }
    }

    /** Mints a session on this chat's connection and attaches it; false after reporting a failure. */
    private suspend fun createAndAttachSession(): Boolean {
        val bridge = chatAuthentication.createSession(cwd, launchEpoch)
        if (bridge == null) {
            if (authentication.value == null) _loadFailed.emit(connectionFailure("Failed to create a new session."))
            return false
        }
        attachSessionBridge(bridge)
        _sessionReady.emit(Unit)
        return true
    }

    private fun attachSessionBridge(bridge: SessionPort) {
        activeSessionId = bridge.sessionId
        sessionBridge = bridge
        pendingModelSelectionId = null
        observeSessionBridge(bridge)
        registerWithHub(bridge)
    }

    /** Tracks this live session in the hub; synchronous so snapshots store under the entry immediately. */
    private fun registerWithHub(bridge: SessionPort) {
        registerHubEntry(sessionId = bridge.sessionId)
    }

    /** Launches snapshot and model-selection collection coroutines. */
    private fun observeSessionBridge(bridge: SessionPort) {
        clearBridgeObservers()
        bridgeObserverJobs =
            listOf(
                scope.launch {
                    val gatewayRunning = gatewayTurns.map { it.turnActive(bridge.sessionId) }.distinctUntilChanged()
                    combine(bridge.snapshot, gatewayRunning, ::mapSnapshot).collect { _sessionSnapshot.value = it }
                },
                scope.launch {
                    bridge.modelSelectionEvents.collect { event ->
                        // Fires [sessionModelUpdated] when the confirmed model matches the
                        // user's pending selection (or the selection is blank).
                        val pendingModel = pendingModelSelectionId
                        if (pendingModel != null &&
                            (event.modelId.isNullOrBlank() || event.modelId == pendingModel)
                        ) {
                            pendingModelSelectionId = null
                            sessionModelUpdated.emit(Unit)
                        }
                    }
                },
            )
    }

    /** Cancels all active bridge observer coroutines. */
    private fun clearBridgeObservers() {
        bridgeObserverJobs.forEach { it.cancel() }
        bridgeObserverJobs = emptyList()
    }

    /**
     * Ensures a connected & initialised session exists: the chat's own, or a minted one while
     * the chat is still creating on arrival. An existing chat never sends into another session.
     * @return the active [SessionPort], or null if connection, load or creation fails.
     */
    private suspend fun ensureSessionReadyForSend(): SessionPort? =
        bridgeOperationMutex.withLock {
            if (authentication.value != null) return@withLock null
            // A transport reset keeps the bridge but drops its SDK session; such a bridge
            // must reattach below before it can prompt.
            sessionBridge
                ?.takeIf { connectionManager.sessions.getSession(it.sessionId) != null }
                ?.let { return@withLock it }
            if (!ensureConnectedAndInitialized()) return@withLock null

            if (activeSessionId != NEW_SESSION_ARG) {
                val outcome = sessionLoadCoordinator.run(sessionId = activeSessionId)
                report(outcome)
                return@withLock sessionBridge
            }
            chatAuthentication.createSession(cwd, launchEpoch)?.also {
                attachSessionBridge(it)
                _sessionReady.emit(Unit)
            }
        }

    /** Clears the bridge reference, pending selection, and all observers. */
    private fun invalidateActiveBridge() {
        sessionBridge = null
        pendingModelSelectionId = null
        _sessionSnapshot.value = null
        clearBridgeObservers()
    }

    /** Publishes the current agent capabilities from the connection manager. */
    private fun publishCapabilities() {
        connectionManager.agentCapabilities.value?.let { caps ->
            currentAcpCapabilities = caps
            _agentCapabilities.value = mapCapabilities(caps)
        }
    }
}

private fun hasPromptContent(
    text: String,
    images: List<ChatImageData>,
    files: List<ChatFileData>,
    audios: List<ChatAudioData>,
    resourceLinks: List<ChatPromptResourceLink>,
): Boolean =
    text.isNotBlank() || images.isNotEmpty() || files.isNotEmpty() || audios.isNotEmpty() || resourceLinks.isNotEmpty()

/** Why the agent cannot take this prompt's images, audio or files, or null when it can (or has not said). */
internal fun sendCapabilityRejection(
    capabilities: AgentCapabilities?,
    images: List<ChatImageData>,
    audios: List<ChatAudioData>,
    files: List<ChatFileData>,
): String? =
    when {
        capabilities == null -> {
            null
        }

        images.isNotEmpty() && !capabilities.promptCapabilities.image -> {
            "This agent does not advertise image prompt support."
        }

        audios.isNotEmpty() && !capabilities.promptCapabilities.audio -> {
            "This agent does not advertise audio prompt support."
        }

        files.isNotEmpty() && !capabilities.promptCapabilities.embeddedContext -> {
            "This agent does not advertise file attachment support."
        }

        else -> {
            null
        }
    }
