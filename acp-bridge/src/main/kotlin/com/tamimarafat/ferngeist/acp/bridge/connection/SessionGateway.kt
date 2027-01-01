package com.tamimarafat.ferngeist.acp.bridge.connection

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.client.Client
import com.agentclientprotocol.client.ClientSession
import com.agentclientprotocol.common.Event
import com.agentclientprotocol.model.ContentBlock
import com.agentclientprotocol.model.PermissionOptionId
import com.agentclientprotocol.model.RequestPermissionOutcome
import com.agentclientprotocol.model.SessionConfigId
import com.agentclientprotocol.model.SessionConfigOptionValue
import com.agentclientprotocol.model.SessionId
import com.agentclientprotocol.model.SessionModeId
import com.agentclientprotocol.model.SessionUpdate
import com.agentclientprotocol.rpc.MethodName
import com.tamimarafat.ferngeist.acp.bridge.connection.callbacks.BridgeSessionOperations
import com.tamimarafat.ferngeist.acp.bridge.connection.callbacks.ElicitationFlow
import com.tamimarafat.ferngeist.acp.bridge.connection.callbacks.ElicitationMappers
import com.tamimarafat.ferngeist.acp.bridge.connection.callbacks.PermissionFlow
import com.tamimarafat.ferngeist.acp.bridge.connection.callbacks.STEERING_METHOD
import com.tamimarafat.ferngeist.acp.bridge.connection.callbacks.parseSteerOutcome
import com.tamimarafat.ferngeist.acp.bridge.connection.callbacks.steerFailureOutcome
import com.tamimarafat.ferngeist.acp.bridge.connection.callbacks.steeringParams
import com.tamimarafat.ferngeist.acp.bridge.connection.catchup.CatchUpAttach
import com.tamimarafat.ferngeist.acp.bridge.connection.catchup.HISTORY_METHOD
import com.tamimarafat.ferngeist.acp.bridge.connection.catchup.clientIdMeta
import com.tamimarafat.ferngeist.acp.bridge.connection.catchup.deliveredOnce
import com.tamimarafat.ferngeist.acp.bridge.connection.catchup.gatewayTurnDurationMs
import com.tamimarafat.ferngeist.acp.bridge.connection.catchup.loadOlderTurns
import com.tamimarafat.ferngeist.acp.bridge.connection.catchup.replyHistoryCursor
import com.tamimarafat.ferngeist.acp.bridge.connection.catchup.replyTurnActive
import com.tamimarafat.ferngeist.acp.bridge.connection.catchup.tailLoadMeta
import com.tamimarafat.ferngeist.acp.bridge.connection.catchup.updateSeq
import com.tamimarafat.ferngeist.acp.bridge.session.AppSessionEvent
import com.tamimarafat.ferngeist.acp.bridge.session.CatchUpCursor
import com.tamimarafat.ferngeist.acp.bridge.session.SessionBridge
import com.tamimarafat.ferngeist.acp.bridge.session.SessionConfigValue
import com.tamimarafat.ferngeist.acp.bridge.session.SessionLoadState
import com.tamimarafat.ferngeist.acp.bridge.session.SessionPort
import com.tamimarafat.ferngeist.acp.bridge.session.beginHydration
import com.tamimarafat.ferngeist.acp.bridge.session.completeHydration
import com.tamimarafat.ferngeist.acp.bridge.session.failHydration
import com.tamimarafat.ferngeist.acp.bridge.session.markReady
import com.tamimarafat.ferngeist.core.model.ChatFileData
import com.tamimarafat.ferngeist.core.model.ChatImageData
import com.tamimarafat.ferngeist.core.model.NEW_SESSION_ARG
import com.tamimarafat.ferngeist.core.model.PromptExtras
import com.tamimarafat.ferngeist.core.model.SteerOutcome
import com.tamimarafat.ferngeist.core.model.content.userContentBlocks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds

/**
 * Owns session-level ACP protocol operations for all active sessions.
 *
 * SessionGateway is the bridge between the thin [AcpConnection] shell and
 * the ACP SDK's [ClientSession] lifecycle. It handles creation, loading, prompt
 * streaming, cancellation, mode/model/config changes, and permission resolution.
 *
 * Each method follows the same pattern: resolve the SDK [ClientSession] from the
 * [AcpSessionRegistry], emit RPC diagnostics, run the SDK call, and forward any
 * resulting events to the correct [SessionBridge] via [emitToBridge].
 *
 * @property connection provides the SDK client, diagnostics store, and auth helpers
 * @property permissionFlow tracks pending permission completable-futures
 * @property elicitationFlow tracks pending elicitation completable-futures
 * @property bridgeFactory creates a [SessionBridge] wired to the thin shell, over the chat's runtime
 * @property idleClock runs the attach idle deadline; real time, see [failingWhenIdle]
 */
@Suppress("TooManyFunctions")
internal class SessionGateway(
    private val connection: AcpConnection,
    private val permissionFlow: PermissionFlow,
    private val elicitationFlow: ElicitationFlow,
    private val bridgeFactory: suspend (String) -> SessionBridge,
    private val scope: CoroutineScope,
    private val idleClock: CoroutineDispatcher = Dispatchers.Default,
) {
    private val sessionRegistry = AcpSessionRegistry(scope, ::shouldCloseSdkSession)
    private val observerJobs = ConcurrentHashMap<String, Job>()

    /**
     * Session ids whose current turn was explicitly cancelled through [cancelSession].
     * A prompt stream that ends without a terminal `PromptResponseEvent` then reports
     * `"cancelled"` instead of the misleading `"end_turn"`. Each entry is consumed —
     * and cleared — at the end of its turn so a later turn is not mislabelled.
     */
    private val cancelsRequested = ConcurrentHashMap.newKeySet<String>()

    // shortcut: one lock per session id ever attached, never pruned; prune on teardown if ids grow unbounded.
    private val attachLocks = ConcurrentHashMap<String, Mutex>()

    /** Timing of each in-flight attach, keyed by session id; see [AttachTiming]. */
    private val attachTimings = ConcurrentHashMap<String, AttachTiming>()

    /** Working directory of each registered session, kept so a reconnect can re-attach it. */
    private val sessionCwds = ConcurrentHashMap<String, String>()

    /** The registered sessions and their working directories. */
    fun registeredSessionCwds(): Map<String, String> =
        // ConcurrentHashMap's toMap() shortcut for size==1 can throw
        // NoSuchElementException under concurrent removal, so snapshot via
        // entries instead.
        sessionCwds.entries.associate { it.key to it.value }

    /**
     * Creates a new ACP session and returns a [SessionPort] for the chat layer.
     *
     * Internally this sends a `session/new` RPC, [registerSession] maps the SDK
     * [ClientSession] capabilities (modes, models, config options) into events.
     * Auth-required errors are re-thrown so the facade can prompt re-auth; other
     * errors are recorded in diagnostics and null is returned. [epoch] is the gateway's
     * numbering of the agent process, when the launch reported one.
     */
    @OptIn(UnstableApi::class)
    suspend fun createSession(
        cwd: String = "",
        epoch: String? = null,
    ): SessionPort? {
        if (cwd.isBlank()) {
            connection.diagnosticsStore.appendError("session/new", "Refusing to create session: blank cwd")
            return null
        }
        val client =
            connection.sdkClient
                ?: throw AcpDisconnectedException()
        connection.requireSignedIn()
        return runCatching {
            connection.diagnosticsStore.appendRpcEntry(RpcDirection.OUTBOUND_REQUEST, "session/new")
            var operations: BridgeSessionOperations? = null
            val session =
                client.newSession(
                    sessionParameters = connection.sessionParameters(cwd),
                    operationsFactory = { id, _ -> operationsFor(id.value).also { operations = it } },
                )
            registerSession(session, cwd, checkNotNull(operations))
                .also { bridge -> epoch?.let { bridge.runtime.catchUpFrom(it) } }
        }.getOrElse {
            connection.toAuthRequiredException(it)?.let { error -> throw error }
            connection.diagnosticsStore.appendError(
                "session/new",
                formatAcpErrorMessage(it, "Failed to create session"),
            )
            null
        }
    }

    /**
     * Attaches to an existing session through the RPC the agent advertises:
     * `session/load` (history replay) or `session/resume` (reattach only) — see
     * [SessionAttachRpc].
     *
     * Short-circuits if the session is already in the registry. Otherwise the
     * bridge is registered *before* the RPC so `notify()` callbacks during the
     * attach have a target for history buffering ([SessionBridge.beginHydration]),
     * and the buffered history is committed afterwards
     * ([SessionBridge.completeHydration]). A resume replays nothing, so its bridge
     * simply publishes its empty snapshot.
     *
     * A bridge following the gateway's numbering under [epoch] (any, when null) first tries a
     * [catchUp].
     *
     * Attaches of one session run one at a time: a reconnect's restore and a chat's own load
     * can overlap, and a failed attach's teardown would close the bridge the other still holds.
     * A later attach then finds the session loaded, or runs afresh.
     *
     * [onBridge] gets the bridge before the attach RPC, so the caller can watch a replay rebuild it.
     */
    suspend fun attachSession(
        rpc: SessionAttachRpc,
        sessionId: String,
        cwd: String,
        epoch: String? = null,
        onBridge: (SessionPort) -> Unit = {},
    ): SessionPort? {
        // The new-chat placeholder is a route value, not a session: an agent that loads or resumes
        // an unknown id may create one under it, and every later tap on that chat mints anew.
        require(sessionId != NEW_SESSION_ARG) { "The new-chat placeholder is not a session id" }
        return attachLocks.computeIfAbsent(sessionId) { Mutex() }.withLock {
            attachLocked(rpc, sessionId, cwd, epoch, onBridge)
        }
    }

    @OptIn(UnstableApi::class)
    private suspend fun attachLocked(
        rpc: SessionAttachRpc,
        sessionId: String,
        cwd: String,
        epoch: String?,
        onBridge: (SessionPort) -> Unit,
    ): SessionPort? {
        getLoadedSession(sessionId)?.let { existing -> return existing }

        val client =
            connection.sdkClient
                ?: throw AcpDisconnectedException()
        connection.diagnosticsStore.appendRpcEntry(RpcDirection.OUTBOUND_REQUEST, rpc.rpc)
        val bridge =
            sessionRegistry.getBridge(sessionId) ?: bridgeFactory(sessionId).also {
                sessionRegistry.storeBridge(sessionId, it)
            }
        bridge.runtime.beginAttach()
        onBridge(bridge)
        val timing = AttachTiming().also { attachTimings[sessionId] = it }
        var succeeded = false
        try {
            return failingWhenIdle(timing, idleClock) {
                val caughtUp = bridge.runtime.catchUpFrom(epoch)?.let { catchUp(client, rpc, bridge, cwd, it) }
                caughtUp ?: attachAndHydrate(client, rpc, sessionId, cwd)
            }.also { succeeded = it != null }
        } finally {
            attachTimings.remove(sessionId, timing)
            // A failed attach still applies a turn end the gateway reported; it learned nothing else.
            if (!succeeded) bridge.runtime.settleAttach(turnRunning = null)
            reportAttachTiming(rpc, sessionId, timing, succeeded)
        }
    }

    /** A catch-up reattach of [bridge] (see [CatchUpAttach]); null when the resume fails. */
    private suspend fun catchUp(
        client: Client,
        rpc: SessionAttachRpc,
        bridge: SessionBridge,
        cwd: String,
        cursor: CatchUpCursor,
    ): SessionPort? {
        val canLoad = rpc == SessionAttachRpc.LOAD
        val parameters = connection.sessionParameters(cwd)
        val attached =
            with(catchUpAttach) {
                client.attach(bridge, parameters, cursor, canLoad) { session, operations ->
                    registerSession(session, cwd, operations)
                }
            }
        return attached?.getOrElse { error -> handleSessionAttachFailure(error, bridge.sessionId, rpc) }
    }

    @OptIn(UnstableApi::class)
    private suspend fun attachAndHydrate(
        client: Client,
        rpc: SessionAttachRpc,
        sessionId: String,
        cwd: String,
    ): SessionPort? {
        val result =
            runCatching {
                val bridge = sessionRegistry.getBridge(sessionId) ?: error("Session bridge missing for $sessionId")
                // Only a load replays history into the bridge. A resume replays nothing, so
                // hydrating would wipe the transcript a reattached bridge still holds.
                if (rpc == SessionAttachRpc.LOAD) bridge.beginHydration()

                val operations = operationsFor(sessionId)
                val session =
                    when (rpc) {
                        SessionAttachRpc.LOAD -> {
                            val parameters = connection.sessionParameters(cwd, tailLoadMeta())
                            client.loadSession(SessionId(sessionId), parameters, operations)
                        }

                        SessionAttachRpc.RESUME -> {
                            client.resumeSession(SessionId(sessionId), connection.sessionParameters(cwd), operations)
                        }
                    }
                val registeredBridge = registerSession(session, cwd, operations)
                // The gateway's word on the turn; a direct agent's reply has none, and closes it.
                val running = replyTurnActive(operations.setup?._meta) == true
                if (rpc == SessionAttachRpc.LOAD) {
                    registeredBridge.completeHydration(running, replyHistoryCursor(operations.setup?._meta))
                }
                registeredBridge.runtime.settleAttach(turnRunning = running)
                registeredBridge
            }
        return result.getOrElse { error ->
            // The idle deadline ([failingWhenIdle]) arrives here as a cancellation — but it
            // is an attach failure, not the caller going away. Without the teardown below
            // the bridge stays registered and HYDRATING for the life of the process, and
            // the screen keeps rendering its spinner.
            if (error is AcpAttachStalledException) {
                return@getOrElse handleSessionAttachFailure(error, sessionId, rpc)
            }
            // A cancelled caller (the chat screen closed mid-attach) is not a
            // failure: rethrow so no local session state is destroyed for an exit.
            if (error is CancellationException) throw error
            handleSessionAttachFailure(error, sessionId, rpc)
        }
    }

    /**
     * Routes a failed `session/load` or `session/resume` to the appropriate
     * recovery: an auth-required error rethrows, any other failure is logged and
     * rethrown with the agent's own message.
     *
     * The `failHydration` + [clearSessionState] teardown runs in [NonCancellable]:
     * `failHydration` takes the runtime mutex, so on an already-cancelled context the
     * lock acquisition would throw before [clearSessionState] runs, stranding the
     * bridge in HYDRATING.
     *
     * @param rpc the attach RPC that failed, for diagnostics and the failure label.
     */
    private suspend fun handleSessionAttachFailure(
        error: Throwable,
        sessionId: String,
        rpc: SessionAttachRpc,
    ): SessionPort? {
        connection.toAuthRequiredException(error)?.let { authError -> throw authError }

        val message =
            formatAcpErrorMessage(
                error,
                rpc.failureLabel,
            )
        withContext(NonCancellable) {
            sessionRegistry.getBridge(sessionId)?.failHydration(message)
            clearSessionState(sessionId, closeBridge = true)
        }
        connection.diagnosticsStore.appendError(rpc.rpc, message)
        throw error
    }

    /**
     * Sends a user prompt message (text + optional images) to a session.
     *
     * The flow:
     * 1. Resolves the [SessionBridge] and SDK [ClientSession] from the registry.
     * 2. Emits an optimistic [AppSessionEvent.UserMessage] so the UI updates
     *    before the server round-trip completes.
     * 3. Streams prompt events from the SDK, mapping each [SessionUpdate] and
     *    terminal [Event.PromptResponseEvent] to [AppSessionEvent] values. The
     *    stream is collected on the bridge's own scope ([SessionBridge.startTurn])
     *    so a cancelled caller cannot abort the turn, then merely awaited here.
     * 4. The turn's terminal event comes from the prompt stream's
     *    [Event.PromptResponseEvent]. A prompt sent on an earlier connection gets its
     *    terminal notice from the gateway instead ([SessionGateway.endRemoteTurn]).
     */
    suspend fun sendSessionMessage(
        sessionId: String,
        blocks: List<ContentBlock>,
        clientId: String? = null,
    ) {
        val bridge =
            sessionRegistry.getBridge(sessionId) ?: error("Session bridge missing for sessionId=$sessionId")
        val session =
            sessionRegistry.getSdkSession(sessionId) ?: error("SDK session missing for sessionId=$sessionId")

        connection.diagnosticsStore.appendRpcEntry(RpcDirection.OUTBOUND_REQUEST, "session/prompt")

        // User message already added optimistically by onLocalPromptStarted; omitted here to
        // avoid duplication.

        // session.prompt returns a cold flow; .collect is terminal and suspends
        // until the entire prompt turn completes (all updates + final response).
        // The turn must outlive this caller: a chat screen's viewModelScope is
        // cancelled when the user navigates away, and cancelling this collector
        // would make the SDK send a `$/cancelRequest`, aborting the agent mid-turn
        // with no terminal event — stranding the transcript in a streaming state.
        // startTurn runs it on the bridge's own scope, which lives until the
        // session is torn down.
        // Awaiting merely joins the turn: if this caller is cancelled (the chat screen
        // closed) the cancellation propagates from here while the turn keeps running on
        // the bridge scope, emitting its own terminal event when the agent finishes.
        awaitTurn(bridge.startTurn { collectPromptTurn(sessionId, session, bridge, blocks, clientId) })
    }

    /**
     * Steers a prompt into [sessionId]'s running turn (see SessionSteering.kt). A refusal,
     * including an agent without the method, reads as [SteerOutcome.NOT_CONSUMED] so the
     * caller falls back to an ordinary prompt; a request cut off before its reply reads as
     * [SteerOutcome.UNCONFIRMED].
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun steerSession(
        sessionId: String,
        content: String,
        images: List<ChatImageData>,
        files: List<ChatFileData>,
        extras: PromptExtras = PromptExtras(),
    ): SteerOutcome {
        val client = connection.sdkClient ?: return SteerOutcome.NOT_CONSUMED
        connection.diagnosticsStore.appendRpcEntry(RpcDirection.OUTBOUND_REQUEST, STEERING_METHOD)
        return try {
            val params =
                steeringParams(
                    sessionId,
                    userContentBlocks(content, images, files, extras.audios, extras.resourceLinks),
                )
            parseSteerOutcome(client.protocol.sendRequestRaw(MethodName(STEERING_METHOD), params))
        } catch (e: Exception) {
            // A dropped transport cancels the request, not this caller: rethrowing that would
            // silently end the caller's coroutine (see [awaitTurn]).
            currentCoroutineContext().ensureActive()
            connection.diagnosticsStore.appendError(STEERING_METHOD, e.message ?: e.toString())
            steerFailureOutcome(e)
        }
    }

    /**
     * Joins [turn]. A cancelled caller rethrows as-is. A live caller whose turn was
     * cancelled under it (the transport dropped) gets a failure instead: a bare
     * CancellationException would silently end the caller's own coroutine. The
     * cancellation is not chained as the cause: error formatting reads a cancelled cause
     * as a user cancel and would hide the disconnect behind a generic message.
     */
    private suspend fun awaitTurn(turn: Deferred<Unit>) {
        try {
            turn.await()
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            throw AcpDisconnectedException()
        }
    }

    /**
     * Collects one prompt turn and maps it onto the bridge's event stream.
     *
     * Runs on the bridge's own scope (see [sendSessionMessage]) so it survives a
     * cancelled caller. The turn ends on the prompt stream's terminal
     * [Event.PromptResponseEvent]; an interrupted or failed stream ends it with a
     * [AppSessionEvent.TurnComplete] of its own, because no awaiter may be left to run
     * the rollback.
     *
     * A synthetic end reports `"cancelled"` (the user's cancel), `"dropped"` (the stream
     * was cut off under the turn) or `"error"` (its stream failed) - never `"end_turn"`, which would claim a success no
     * reply established. The cancel mark is consumed either way so the next turn starts
     * clean.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun collectPromptTurn(
        sessionId: String,
        session: ClientSession,
        bridge: SessionBridge,
        blocks: List<ContentBlock>,
        clientId: String?,
    ) {
        // Start clean: a cancel that arrived after the previous turn had already
        // finished must not mislabel this one.
        cancelsRequested.remove(sessionId)
        try {
            session
                .prompt(blocks, clientId?.let(::clientIdMeta))
                .answerProvesDelivery(bridge, clientId)
                .deliveredOnce(bridge, clientId)
                .collect { event -> forwardPromptEvent(bridge, event, clientId) }
        } catch (error: CancellationException) {
            // Interrupted (transport reset) or torn down with the session. Either way the
            // turn is over: without a terminal event the bridge would read as streaming
            // forever, and the hub would never evict it or let it be closed. No reply
            // settled it, so the status must not claim the success `end_turn` would. Only a
            // cancel the user asked for reads as one; otherwise the agent may still be running.
            withContext(NonCancellable) {
                val reason = turnEndReason(sessionId, AppSessionEvent.STOP_REASON_DROPPED)
                bridge.emitEvent(AppSessionEvent.TurnComplete(reason, confirmed = false), closesPrompt = true)
            }
            throw error
        } catch (error: Exception) {
            // This turn runs on the bridge scope, so whoever started it may already
            // be gone (the chat screen closed). Nobody is left to run the rollback
            // in that case, so end the turn here — otherwise a transport or SDK
            // failure after navigation leaves the optimistic bubble streaming
            // forever. Still rethrown so a live awaiter can surface the error.
            connection.diagnosticsStore.appendError("session/prompt", formatAcpErrorMessage(error, "Prompt failed"))
            // A cancel the user already asked for still owns the outcome; otherwise the
            // stream failed, which is an error rather than a completion.
            val reason = turnEndReason(sessionId, AppSessionEvent.STOP_REASON_FAILED)
            bridge.emitEvent(AppSessionEvent.TurnComplete(reason, confirmed = false), closesPrompt = true)
            throw error
        }
    }

    /**
     * The user's cancel owns the turn's outcome; without one the turn ended with no reply,
     * so it keeps the [fallback] reason instead of claiming a success.
     */
    private fun turnEndReason(
        sessionId: String,
        fallback: String,
    ): String = if (cancelsRequested.remove(sessionId)) AppSessionEvent.STOP_REASON_CANCELLED else fallback

    /** A reply proves [clientId]'s prompt reached the agent; the proof lands before the turn end. */
    private suspend fun forwardPromptEvent(
        bridge: SessionBridge,
        event: Event,
        clientId: String?,
    ) {
        when (event) {
            is Event.SessionUpdateEvent -> {
                val appEvent = AcpSessionUpdateMapper.mapSessionUpdateToEvent(event.update)
                if (appEvent != null) {
                    bridge.emitEvent(appEvent, updateSeq(event.update))
                }
            }

            is Event.PromptResponseEvent -> {
                clientId?.let { bridge.emitEvent(AppSessionEvent.PromptDelivered(it)) }
                bridge.emitEvent(
                    AppSessionEvent.TurnComplete(
                        AcpSessionUpdateMapper.mapStopReason(
                            event.response.stopReason,
                        ),
                        gatewayTurnDurationMs(event.response._meta),
                    ),
                    closesPrompt = true,
                )
            }
        }
    }

    /**
     * Cancels the current streaming turn via `session/cancel` RPC.
     *
     * On success the session is marked as having a cancel in flight (so a prompt
     * stream that dies without a terminal event reports `"cancelled"`), and pending
     * elicitations are cancelled. The SDK answers the pending permission requests
     * itself, which drops their cards, see [BridgeSessionOperations.requestPermissions].
     * A failure is recorded and **propagates**. Swallowing it here left the UI
     * reporting a cancelled turn the agent never received, and made both of
     * [AcpChatSessionFacade.cancelStreaming]'s failure branches unreachable. False when the
     * session is not attached, so no cancel went out.
     */
    suspend fun cancelSession(sessionId: String): Boolean {
        val session = sessionRegistry.getSdkSession(sessionId) ?: return false
        // Mark before the RPC: the prompt stream can finish while cancel() is still
        // in flight, and it consumes this mark to report "cancelled". Marking after
        // the call would let that turn report itself failed and leave the mark behind.
        cancelsRequested += sessionId
        val outcome =
            runCatching {
                connection.diagnosticsStore.appendRpcEntry(RpcDirection.OUTBOUND_REQUEST, "session/cancel")
                session.cancel()
            }
        outcome.onFailure { error ->
            connection.diagnosticsStore.appendError("session/cancel", formatAcpErrorMessage(error, "Cancel failed"))
            // Unmark before rethrowing: no cancel reached the agent, so a prompt stream
            // that ends now must not report itself as cancelled.
            cancelsRequested -= sessionId
        }
        outcome.getOrThrow()

        elicitationFlow.cancelPendingForSession(sessionId).forEach { key ->
            emitToBridge(sessionId, AppSessionEvent.ElicitationResolved(key))
        }
        return true
    }

    /**
     * Sets the session's active mode via `session/set_mode` RPC.
     *
     * The failure propagates. Diagnostics-only was not enough: [SessionBridge] emits
     * its optimistic config event regardless of this call's outcome, so a rejected
     * mode rendered as the current one with no error anywhere.
     */
    suspend fun setSessionMode(
        sessionId: String,
        modeId: String,
    ) {
        val session = sessionRegistry.getSdkSession(sessionId) ?: return
        val _ =
            runCatching {
                connection.diagnosticsStore.appendRpcEntry(RpcDirection.OUTBOUND_REQUEST, "session/set_mode")
                session.setMode(SessionModeId(modeId))
            }.onFailure {
                connection.diagnosticsStore.appendError(
                    "session/set_mode",
                    formatAcpErrorMessage(it, "Set mode failed"),
                )
            }.getOrThrow()
    }

    /** Sets the session's legacy model via `session/set_model` RPC (unstable ACP API). */
    @OptIn(UnstableApi::class)
    suspend fun setSessionModel(
        sessionId: String,
        modelId: String,
    ) {
        val session = sessionRegistry.getSdkSession(sessionId) ?: return
        val _ =
            runCatching {
                connection.diagnosticsStore.appendRpcEntry(RpcDirection.OUTBOUND_REQUEST, "session/set_model")
                session.setModel(com.agentclientprotocol.model.ModelId(modelId))
            }.onFailure {
                connection.diagnosticsStore.appendError(
                    "session/set_model",
                    formatAcpErrorMessage(it, "Set model failed"),
                )
            }.getOrThrow()
    }

    /**
     * Sets a native configuration option via `session/set_config_option` RPC.
     *
     * To keep dependent options (e.g. model-specific reasoning effort lists) immediately
     * in sync, we mirror the authoritative response into the bridge even when the server
     * does not emit a separate config_option_update notify.
     */
    @OptIn(UnstableApi::class)
    suspend fun setSessionConfigOption(
        sessionId: String,
        optionId: String,
        value: SessionConfigValue,
    ) {
        val session = sessionRegistry.getSdkSession(sessionId) ?: return
        runCatching {
            connection.diagnosticsStore.appendRpcEntry(
                RpcDirection.OUTBOUND_REQUEST,
                "session/set_config_option",
            )
            val response = session.setConfigOption(SessionConfigId(optionId), value.toSdkValue())
            // NOTE: Mirror the authoritative response to the bridge even when the server
            // does not emit a separate config_option_update notification.
            emitToBridge(
                sessionId,
                AppSessionEvent.ConfigOptionsUpdated(
                    options =
                        response.configOptions.map(
                            AcpSessionUpdateMapper::mapSdkConfigOption,
                        ),
                ),
            )
        }.onFailure {
            connection.diagnosticsStore.appendError(
                "session/set_config_option",
                formatAcpErrorMessage(it, "Set config option failed"),
            )
        }.getOrThrow()
    }

    /**
     * Resolves a pending permission request by completing its deferred outcome
     * with the user's selected option. Emits a [ToolPermissionResolved] event so
     * the UI removes the permission card.
     */
    suspend fun respondPermissionSelected(
        sessionId: String,
        toolCallId: String,
        optionId: String,
    ) {
        val pending = permissionFlow.takePending(sessionId, toolCallId) ?: return
        pending.complete(
            RequestPermissionOutcome.Selected(PermissionOptionId(optionId)),
        )
        emitToBridge(sessionId, AppSessionEvent.ToolPermissionResolved(toolCallId))
    }

    /**
     * Cancels a pending permission request by completing its deferred outcome
     * with [RequestPermissionOutcome.Cancelled].
     */
    suspend fun respondPermissionCancelled(
        sessionId: String,
        toolCallId: String,
    ) {
        val pending = permissionFlow.takePending(sessionId, toolCallId) ?: return
        pending.complete(RequestPermissionOutcome.Cancelled)
        emitToBridge(sessionId, AppSessionEvent.ToolPermissionResolved(toolCallId))
    }

    /**
     * Accepts a pending elicitation with the user's answers, resolving the
     * agent's `elicitation/create` call. Emits an [ElicitationResolved] event so
     * the UI dismisses the sheet.
     */
    @OptIn(UnstableApi::class)
    suspend fun submitElicitation(
        sessionId: String,
        key: String,
        values: Map<String, com.tamimarafat.ferngeist.core.model.ChatElicitationValue>,
    ) {
        val pending = elicitationFlow.takePending(key) ?: return
        pending.deferred.complete(ElicitationMappers.toAcceptResponse(values))
        emitToBridge(sessionId, AppSessionEvent.ElicitationResolved(key))
    }

    /** Declines a pending elicitation: the user explicitly refused the request. */
    @OptIn(UnstableApi::class)
    suspend fun declineElicitation(
        sessionId: String,
        key: String,
    ) {
        val pending = elicitationFlow.takePending(key) ?: return
        pending.deferred.complete(ElicitationMappers.declineResponse())
        emitToBridge(sessionId, AppSessionEvent.ElicitationResolved(key))
    }

    /** Cancels a pending elicitation: dismissed without choosing. */
    @OptIn(UnstableApi::class)
    suspend fun cancelElicitation(
        sessionId: String,
        key: String,
    ) {
        val pending = elicitationFlow.takePending(key) ?: return
        pending.deferred.complete(ElicitationMappers.cancelResponse())
        emitToBridge(sessionId, AppSessionEvent.ElicitationResolved(key))
    }

    /**
     * Puts older turns above [sessionId]'s transcript, one request at a time and never across an
     * attach; false when they could not be read.
     */
    suspend fun loadOlderHistory(sessionId: String): Boolean =
        attachLocks.computeIfAbsent(sessionId) { Mutex() }.withLock {
            val client = connection.sdkClient
            val bridge = sessionRegistry.getBridge(sessionId)
            // Set only while the session is attached on this connection.
            val cwd = sessionCwds[sessionId]
            if (client == null || bridge == null || cwd == null) return@withLock false
            connection.diagnosticsStore.appendRpcEntry(RpcDirection.OUTBOUND_REQUEST, HISTORY_METHOD)
            runCatching { client.loadOlderTurns(bridge, connection.sessionParameters(cwd)) }
                .onFailure { error ->
                    // A dropped transport cancels the request, not this caller.
                    currentCoroutineContext().ensureActive()
                    connection.diagnosticsStore.appendError(
                        HISTORY_METHOD,
                        formatAcpErrorMessage(error, "Loading earlier messages failed"),
                    )
                }.isSuccess
        }

    /**
     * Returns a session attached on the current connection, or null. A bridge kept
     * across a transport reset is not one until it is attached again.
     */
    fun getSession(sessionId: String): SessionPort? = getLoadedSession(sessionId)

    /**
     * Ends a turn the gateway reports finished on an earlier connection, or while no client
     * was attached. Its terminal reply answered a request this connection never made, so
     * nothing else would close it. Mid-attach the runtime holds it until the attach settles;
     * see [com.tamimarafat.ferngeist.acp.bridge.session.SessionRuntime.beginAttach].
     */
    suspend fun endRemoteTurn(
        sessionId: String,
        stopReason: String,
        durationMs: Long?,
    ) {
        sessionRegistry.getBridge(sessionId)?.emitEvent(AppSessionEvent.TurnComplete(stopReason, durationMs))
    }

    /**
     * Handles the gateway's `_ferngeist/resumed` notice: the agent refused the
     * `session/load` as already loaded, so the gateway restored the session itself and
     * is replaying its buffered updates before answering the load. Those updates arrive
     * as ordinary `session/update` notifications and hydrate through the normal path —
     * nothing here drops, filters or de-duplicates them.
     *
     * The only state it touches is the bridge's load state: if the attach that sent the
     * load has not begun hydration yet, start it now so the replayed frames buffer
     * instead of landing in (and overwriting) the live transcript.
     */
    suspend fun onRemoteResumed(
        sessionId: String,
        replayedFrames: Int,
    ) {
        val bridge = sessionRegistry.getBridge(sessionId)
        if (bridge == null) {
            connection.logError("onRemoteResumed: NO BRIDGE for sessionId=$sessionId")
            connection.diagnosticsStore.appendError(
                "session",
                "Gateway resumed a session this client does not hold: $sessionId",
            )
            return
        }
        if (bridge.snapshot.value.loadState != SessionLoadState.HYDRATING) {
            bridge.beginHydration()
        }
        connection.diagnosticsStore.appendRpcEntry(
            RpcDirection.INBOUND_NOTIFICATION,
            "_ferngeist/resumed",
            summary = "sessionId=$sessionId replayedFrames=$replayedFrames",
        )
    }

    /** Clears all sessions (bridges, SDK sessions, pending permissions). */
    fun clearAllSessions() {
        clearAllSessionState(closeBridges = true)
    }

    /**
     * Drops every session from a connection that is going away but keeps their
     * bridges, ending any turn in flight. The next [attachSession] of a session
     * reuses its bridge, so the transcript and the bridge identity survive.
     */
    fun detachAllSessions() {
        observerJobs.values.forEach { it.cancel() }
        observerJobs.clear()
        sessionCwds.clear()
        sessionRegistry.detachAll()
        permissionFlow.cancelAll()
        elicitationFlow.cancelAll()
    }

    // ---- RPC dispatch bridge ----
    // Bridges between the ACP SDK's ClientSessionOperations callbacks and
    // Ferngeist's AppSessionEvent stream. Each registered session gets an
    // instance of BridgeSessionOperations.

    private val catchUpAttach by lazy { CatchUpAttach(::operationsFor) { connection.logError(it) } }

    private fun operationsFor(sessionId: String) =
        BridgeSessionOperations(
            sessionId = sessionId,
            permissionFlow = permissionFlow,
            elicitationFlow = elicitationFlow,
            attachTiming = { attachTimings[sessionId] },
            emit = { event, updateSeq -> emitToBridge(sessionId, event, updateSeq) },
        )

    /**
     * Registers an SDK session opened in [cwd] and creates/reattaches a [SessionBridge].
     *
     * Maps SDK capabilities (modes, models, config options) into their
     * corresponding [AppSessionEvent] values and forwards them to the bridge.
     * After all initial state is pushed, marks the bridge as ready.
     *
     * @return the concrete [SessionBridge] so callers can invoke bridge-internal
     *         methods ([emitEvent], [markReady], hydration lifecycle).
     */
    private suspend fun registerSession(
        session: ClientSession,
        cwd: String,
        operations: BridgeSessionOperations,
    ): SessionBridge {
        val bridge =
            sessionRegistry.getBridge(session.sessionId.value)
                ?: bridgeFactory(session.sessionId.value)
        sessionRegistry.storeSdkSession(session.sessionId.value, session)
        sessionRegistry.storeBridge(session.sessionId.value, bridge)
        sessionCwds[session.sessionId.value] = cwd

        val setup = checkNotNull(operations.setup) { "The SDK opened ${session.sessionId.value} without its reply" }
        session.pushInitialState(setup) { event -> emitToBridge(session.sessionId.value, event) }

        bridge.markReady()
        observeModels(session)
        return bridge
    }

    /** Forwards the session's later model changes; the job is cancelled in [clearSessionState]. */
    private fun observeModels(session: ClientSession) {
        val sessionId = session.sessionId.value
        val job = session.observeModelChanges(scope) { event -> emitToBridge(sessionId, event) } ?: return
        observerJobs.put(sessionId, job)?.cancel()
    }

    /**
     * Forwards an [AppSessionEvent] to the bridge for the given session ID.
     *
     * Logs an error if no bridge is registered — this should only happen during
     * torn-down sessions or registry corruption.
     */
    private suspend fun emitToBridge(
        sessionId: String,
        event: AppSessionEvent,
        updateSeq: Long? = null,
    ) {
        val bridge = sessionRegistry.getBridge(sessionId)
        if (bridge != null) {
            bridge.emitEvent(event, updateSeq)
            return
        }
        connection.logError(
            "emitToBridge: NO BRIDGE for sessionId=$sessionId, " +
                "available keys=${sessionRegistry.bridgeIds()}",
        )
        connection.diagnosticsStore.appendError(
            "session",
            "Session bridge not found for id: $sessionId",
        )
    }

    /**
     * Logs where an attach spent its time, to logcat (tag `FerngeistLoad`) and the
     * diagnostics RPC log. `wait` (time to the first update) and the share of `span` not
     * spent in `handling` are the agent and gateway; `handling` is this client reducing updates;
     * `tail` is the response after the last update plus committing the hydrated transcript.
     */
    private fun reportAttachTiming(
        rpc: SessionAttachRpc,
        sessionId: String,
        timing: AttachTiming,
        succeeded: Boolean,
    ) {
        val summary = timing.summary(endNanos = System.nanoTime(), succeeded = succeeded)
        val _ = runCatching { android.util.Log.i("FerngeistLoad", "${rpc.rpc} sid=$sessionId $summary") }
        connection.diagnosticsStore.appendRpcEntry(
            if (succeeded) RpcDirection.INBOUND_RESULT else RpcDirection.INBOUND_ERROR,
            rpc.rpc,
            summary = summary,
        )
    }

    /** Clears all bridges, SDK sessions, pending permissions, and reactive observers. */
    private fun clearAllSessionState(closeBridges: Boolean) {
        observerJobs.values.forEach { it.cancel() }
        observerJobs.clear()
        sessionCwds.clear()
        sessionRegistry.clearAll(closeBridges = closeBridges)
        permissionFlow.cancelAll()
        elicitationFlow.cancelAll()
    }

    /**
     * Clears a single session: SDK session, bridge, its pending permissions, and
     * the model observer launched by [observeModels].
     */
    private fun clearSessionState(
        sessionId: String,
        closeBridge: Boolean,
    ) {
        observerJobs.remove(sessionId)?.cancel()
        sessionCwds.remove(sessionId)
        sessionRegistry.clearSession(sessionId, closeBridge = closeBridge)
        permissionFlow.cancelForSession(sessionId)
        elicitationFlow.cancelForSession(sessionId)
    }

    /**
     * Whether the SDK session's `close()` should be invoked when it is cleared
     * from the registry. Only close sessions when the agent advertises the
     * `session/close` capability; otherwise closing would error out (the method
     * is not implemented by the agent) and leave the agent-side session running.
     */
    @OptIn(UnstableApi::class)
    private fun shouldCloseSdkSession(): Boolean =
        connection.agentCapabilities.value
            ?.sessionCapabilities
            ?.close != null

    /** Returns a loaded session port if the SDK session exists in the registry. */
    private fun getLoadedSession(sessionId: String): SessionPort? {
        if (!sessionRegistry.hasSdkSession(sessionId)) return null
        return sessionRegistry.getPort(sessionId)
    }
}

/** Converts a Ferngeist [SessionConfigValue] to the SDK's wire format. */
@OptIn(UnstableApi::class)
private fun SessionConfigValue.toSdkValue(): SessionConfigOptionValue =
    when (this) {
        is SessionConfigValue.StringValue -> SessionConfigOptionValue.of(value)
        is SessionConfigValue.BoolValue -> SessionConfigOptionValue.of(value)
        is SessionConfigValue.UnknownValue -> error("Unsupported config option value: $this")
    }

/**
 * Splits one `session/load` (or `session/resume`) into time spent waiting on the agent and
 * gateway versus time spent handling replayed updates here. Updates for one session arrive
 * sequentially, so [record] needs no locking.
 */
internal class AttachTiming(
    private val startNanos: Long = System.nanoTime(),
) {
    private var updates = 0
    private var firstNanos = 0L
    private var lastNanos = 0L
    private var handlingNanos = 0L
    private val handled = MutableStateFlow(0)

    /** Updates handled so far, which [failingWhenIdle] watches. */
    val handledUpdates: StateFlow<Int> get() = handled

    fun record(
        receivedNanos: Long,
        handledNanos: Long,
    ) {
        if (updates == 0) firstNanos = receivedNanos
        updates++
        lastNanos = handledNanos
        handlingNanos += handledNanos - receivedNanos
        handled.value = updates
    }

    fun summary(
        endNanos: Long,
        succeeded: Boolean,
    ): String {
        fun ms(nanos: Long) = nanos / NANOS_PER_MS
        val outcome = if (succeeded) "ok" else "failed"
        if (updates == 0) return "$outcome total=${ms(endNanos - startNanos)}ms updates=0"
        return "$outcome total=${ms(endNanos - startNanos)}ms " +
            "wait=${ms(firstNanos - startNanos)}ms span=${ms(lastNanos - firstNanos)}ms " +
            "handling=${ms(handlingNanos)}ms tail=${ms(endNanos - lastNanos)}ms updates=$updates"
    }

    private companion object {
        const val NANOS_PER_MS = 1_000_000L
    }
}

/**
 * How long an attach may go with nothing happening. The deadline measures silence, not
 * total time: a long transcript arriving over a slow link keeps loading for as long as it
 * keeps arriving, while a dead link or a stuck agent fails fast.
 */
private val attachIdleTimeout = 10.seconds

/**
 * An attach that went [attachIdleTimeout] with nothing happening. A
 * [CancellationException] so it can stop the attach at whatever it is suspended on,
 * but a failure: the attach paths tear the session down for it, as for any failed attach.
 */
internal class AcpAttachStalledException :
    CancellationException("Nothing arrived for $attachIdleTimeout; the session load stalled.")

/**
 * Runs [attach], cancelling it with [AcpAttachStalledException] once [timing]'s handled updates
 * have not moved for [attachIdleTimeout]. The SDK hands over a load's replay as it arrives, so
 * they track this session alone; other chats' traffic says nothing about it.
 *
 * [idleClock] keeps the deadline on real time whatever the caller's dispatcher: it bounds
 * silence on a network and in our own handling, which a test's virtual clock would skip past.
 */
private suspend fun <T> failingWhenIdle(
    timing: AttachTiming,
    idleClock: CoroutineDispatcher,
    attach: suspend () -> T,
): T =
    coroutineScope {
        val work = async { attach() }
        withContext(idleClock) {
            while (!work.isCompleted) {
                val handled = timing.handledUpdates.value
                val alive =
                    withTimeoutOrNull(attachIdleTimeout) {
                        merge(
                            flow { emit(work.join()) },
                            timing.handledUpdates.filter { it != handled }.map { },
                        ).first()
                    }
                if (alive == null) work.cancel(AcpAttachStalledException())
            }
        }
        work.await()
    }

/** The agent answering proves it holds [clientId]'s prompt, even if the stream dies before its reply. */
private fun Flow<Event>.answerProvesDelivery(
    bridge: SessionBridge,
    clientId: String?,
): Flow<Event> =
    if (clientId == null) {
        this
    } else {
        flow {
            var answered = false
            collect { event ->
                if (!answered && event.isAgentAnswer()) {
                    answered = true
                    bridge.emitEvent(AppSessionEvent.PromptDelivered(clientId))
                }
                emit(event)
            }
        }
    }

/** Only the agent working the turn sends these; commands, usage or mode updates can arrive unprompted. */
private fun Event.isAgentAnswer(): Boolean =
    when ((this as? Event.SessionUpdateEvent)?.update) {
        is SessionUpdate.AgentMessageChunk,
        is SessionUpdate.AgentThoughtChunk,
        is SessionUpdate.ToolCall,
        is SessionUpdate.ToolCallUpdate,
        -> true

        else -> false
    }
