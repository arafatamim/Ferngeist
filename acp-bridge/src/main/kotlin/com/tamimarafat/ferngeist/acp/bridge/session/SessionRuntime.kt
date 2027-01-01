package com.tamimarafat.ferngeist.acp.bridge.session

import com.tamimarafat.ferngeist.acp.bridge.session.blob.cacheReplyBlob
import com.tamimarafat.ferngeist.core.model.ChatElicitationRequest
import com.tamimarafat.ferngeist.core.model.ChatFileData
import com.tamimarafat.ferngeist.core.model.ChatImageData
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.PromptExtras
import com.tamimarafat.ferngeist.core.model.ReplayProgress
import com.tamimarafat.ferngeist.core.model.TurnStatus
import com.tamimarafat.ferngeist.core.model.blob.EmbeddedBlobStore
import com.tamimarafat.ferngeist.core.model.content
import com.tamimarafat.ferngeist.core.model.content.userContentBlocks
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.ComparableTimeMark
import kotlin.time.TimeSource

/**
 * A [SessionRuntime]'s state. All fields are immutable; the runtime's reducer produces new
 * instances. What of it survives process death is
 * [com.tamimarafat.ferngeist.acp.bridge.session.persist.SavedSessionState]'s decision.
 */
internal data class RuntimeData(
    val messages: List<ChatMessage> = emptyList(),
    val isStreaming: Boolean = false,
    val toolCallIndex: Map<String, ToolCallLocation> = emptyMap(),
    val usage: SessionUsage? = null,
    val availableCommands: List<CommandInfo> = emptyList(),
    val commandsAdvertised: Boolean = false,
    val nativeConfigOptions: List<SessionConfigOption> = emptyList(),
    val legacyModes: LegacyModeState? = null,
    val legacyModel: LegacyModelState? = null,
    val title: String? = null,
    val pendingElicitations: List<ChatElicitationRequest> = emptyList(),
    /**
     * Id of the last message when the user stopped the turn, until the next prompt. What
     * the agent still sends goes below it, already closed: some agents (claude-agent-acp)
     * send no turn end after it, which would leave the chat looking busy for good.
     */
    val stoppedAt: String? = null,
    /**
     * This client's `session/prompt` awaits the agent's reply. ACP ends a turn with that reply, so
     * until it comes no other turn end closes the turn, and a stop only asks for it: the SDK refuses
     * the next prompt while this one is open.
     */
    val promptOpen: Boolean = false,
    /**
     * The agent answered this client's last prompt and no turn has started since. Content it still
     * sends lands closed (Hermes runs queued prompts after replying; the SDK can hand over a last
     * update behind the reply), since no turn end would ever close it.
     */
    val turnAnswered: Boolean = false,
    /** The last turn ended on a dropped stream, so the agent may still run it, until an attach settles. */
    val turnUnresolved: Boolean = false,
    /**
     * The most recent turn's terminal outcome, and nothing else: only [TurnStatus.FINISHED]
     * and [TurnStatus.ERROR] are ever written. A new turn clears it, so a stale result is
     * never read as the current one.
     */
    val turnOutcome: TurnStatus = TurnStatus.UNKNOWN,
    /** Permission requests still awaiting the user, so a live turn can be blocked on them. */
    val pendingPermissions: Set<String> = emptySet(),
    /**
     * True once a terminal event settled the current turn. A later rollback of the
     * prompt awaiter must not overwrite that outcome (a cancellation stays cancelled),
     * while a send that failed without any terminal event still becomes an error.
     */
    val turnSettled: Boolean = false,
    val turnCompletionSequence: Long = 0,
    val turnStartedAt: ComparableTimeMark? = null,
    val turnFinishedAt: ComparableTimeMark? = null,
    /** The reply still streaming at the last publish, so its close can be stamped. */
    val openReplyId: String? = null,
    /** The gateway's measure of the turn that just ended, for [stampClosedReply]. */
    val turnDurationMs: Long? = null,
    /**
     * The gateway's update numbering this state follows: the agent process ([epoch]) and the
     * last update applied ([lastSeq]). Moved in the same step as the update, so a saved state
     * and its number always agree and a catch-up resume neither repeats nor skips one.
     */
    val epoch: String? = null,
    val lastSeq: Long = 0,
    /** Set while older turns are still on the gateway; see [SessionRuntime.prependHistory]. */
    val older: HistoryCursor? = null,
    /** Updates a running replay has applied, and how many the gateway said it brings; null before it says. */
    val replayed: Int = 0,
    val replayTotal: Int? = null,
) {
    fun after(updateSeq: Long?): RuntimeData =
        when {
            updateSeq == null -> this

            // The gateway numbers a prompt's echo but sends it only in a catch-up, so a live
            // client sees a skipped number where its prompt was: the gateway took that prompt.
            updateSeq > lastSeq + 1 -> copy(messages = messages.confirmingLastSent(), lastSeq = updateSeq)

            else -> copy(lastSeq = updateSeq)
        }
}

/**
 * This turn opened again, for a gateway that still runs the turn a drop or a restore closed, so
 * its next update lands in the reply it continues; null when it is already open. No start mark:
 * the gateway's `turnStartedAt` is the start, a local one would time the outage.
 */
private fun RuntimeData.reopened(): RuntimeData? {
    if (isStreaming && messages.lastOrNull()?.isStreaming == true) return null
    return copy(
        messages = SessionMessageReducer.reopenTrailingReply(messages),
        isStreaming = true,
        turnOutcome = TurnStatus.UNKNOWN,
        turnSettled = false,
    )
}

/** One update further into a replay; [AppSessionEvent.ReplayTotal] says how many are still to come. */
private fun RuntimeData.counting(event: AppSessionEvent): RuntimeData =
    if (event is AppSessionEvent.ReplayTotal) {
        copy(replayed = 0, replayTotal = event.updates)
    } else {
        copy(replayed = replayed + 1)
    }

/** The replayed transcript stays unpublished until it commits, but its progress shows the replay moving. */
private fun MutableStateFlow<SessionSnapshot>.publishReplayProgress(replay: RuntimeData) {
    // Whole percents, so a long replay publishes a bounded number of steps.
    val percent = replay.replayTotal?.let { (replay.replayed * 100L / it.coerceAtLeast(1)).toInt().coerceAtMost(100) }
    val progress = ReplayProgress(replay.messages.size, percent)
    if (value.replay != progress) value = value.copy(replay = progress)
}

/** An update a catch-up replays in its place, so it is not applied out of order. */
private fun RuntimeData.outOfCatchUpOrder(
    updateSeq: Long?,
    catchingUp: Boolean,
): Boolean = catchingUp && updateSeq != null && updateSeq != lastSeq + 1

/** Confirms the newest prompt this client sent that no echo confirmed yet. */
private fun List<ChatMessage>.confirmingLastSent(): List<ChatMessage> =
    confirmingDelivery(lastOrNull { it.role == ChatMessage.Role.USER && it.clientId != null }?.clientId)

/**
 * The messages a replay leaves. session/load never replays a TurnComplete, so every assistant bubble
 * built by the reducer is left isStreaming=true. Finalize ALL of them (not just the last) so a loaded
 * transcript can never carry a stray streaming flag. [turnEndHeld] and [turnRunning] are as in
 * [SessionRuntime.completeHydration].
 */
private fun finalizedReplay(
    messages: List<ChatMessage>,
    turnEndHeld: Boolean,
    turnRunning: Boolean,
): List<ChatMessage> =
    when {
        turnEndHeld -> {
            SessionMessageReducer.finishStreaming(messages)
        }

        // The gateway still runs the turn: its reply goes on in the last bubble.
        turnRunning -> {
            SessionMessageReducer.reopenTrailingReply(SessionMessageReducer.finishStreaming(messages))
        }

        else -> {
            failUnfinishedToolCalls(
                messages.map { message ->
                    if (message.isStreaming) message.copy(isStreaming = false) else message
                },
            )
        }
    }

/**
 * Owns canonical transcript/session state for one ACP session.
 *
 * SessionRuntime is the single source of truth for a session's UI state. All mutations
 * are serialized through [mutex] to ensure deterministic event ordering. It maintains
 * two copies of state:
 * - [live]: the currently visible state (published to [snapshot])
 * - [buffered]: state accumulated during hydration (session/load replay)
 *
 * Events from the SDK arrive via [onEvent] and are reduced using [SessionMessageReducer]
 * for message changes and a side-field [when] block for auxiliary state (usage, commands,
 * legacy modes, etc.). Config option changes use [SessionConfigPolicy] to centralize
 * compatibility logic between native and legacy options.
 *
 * The runtime held directly by [SessionBridge]; its mutating API stays internal to the
 * bridge and connection layers.
 */
class SessionRuntime(
    private val sessionId: String,
    /** Monotonic clock for segment arrival; null leaves live turns unstamped, as in tests. */
    private val clock: () -> Long? = { null },
    /** Wall clock for when a turn finished, shown to the reader as a time of day. */
    private val wallClock: () -> Long = System::currentTimeMillis,
    internal val blobCache: EmbeddedBlobStore? = null,
    internal val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()

    // Volatile: written under [mutex], read whole by [state] without it, being immutable.
    @Volatile private var live = RuntimeData()
    private var buffered = RuntimeData()
    private var eventSeq = 0L

    /** Between [beginAttach] and its settle; a turn end arriving then is held in [heldTurnEnd]. */
    private var attaching = false
    private var heldTurnEnd: AppSessionEvent.TurnComplete? = null

    /**
     * Between a catch-up cursor handed to an attach and its settle. The gateway streams to a new
     * connection before it answers the resume, then replays those updates among the ones after the
     * cursor, gaplessly: only the next number is applied, so one that outran the replay lands once.
     */
    private var catchingUp = false

    /** From a replay's start until its commit, [live] is not a transcript a catch-up can build on. */
    private var uncommitted = false

    /** What the last attach learned about the gateway; see [SessionSnapshot.dropsRepeatPrompts]. */
    private var dropsRepeatPrompts: Boolean? = false

    /** The last attach left updates it could not refill; see [SessionSnapshot.historyGap]. */
    private var historyGap = false

    private val _snapshot =
        MutableStateFlow(
            SessionSnapshot(
                sessionId = sessionId,
                loadState = SessionLoadState.READY,
            ),
        )
    val snapshot: StateFlow<SessionSnapshot> = _snapshot.asStateFlow()

    internal val historyCursor: HistoryCursor? get() = live.older

    suspend fun beginHydration() {
        mutex.withLock {
            debug { "beginHydration: clearing buffered/live snapshot view" }
            buffered = RuntimeData()
            uncommitted = true
            // `usage` is deliberately NOT cleared here: it describes the context window of
            // this same session, and agents only emit `usage_update` at the end of a turn
            // (never during a `session/load` replay). Clearing it would blank the context
            // indicator until the next turn finishes.
            _snapshot.value =
                _snapshot.value.copy(
                    loadState = SessionLoadState.HYDRATING,
                    replay = ReplayProgress(),
                    messages = emptyList(),
                    isStreaming = false,
                    availableCommands = emptyList(),
                    commandsAdvertised = false,
                    error = null,
                    // A load replay carries no outcome; claiming the previous one would
                    // paint a finished turn over a transcript that is being replaced.
                    turnStatus = TurnStatus.UNKNOWN,
                    turnStatusSince = null,
                    turnSettledAt = null,
                )
        }
    }

    /**
     * Commits the replay. [turnRunning]: the gateway reports a turn still running behind it, so
     * the session stays busy until that turn's end arrives; the replay is folded here instead,
     * since the [AppSessionEvent.TurnEndUnheard] that would fold it also ends the turn. A turn end
     * held by the attach also keeps it open, so [settleAttach] closes (and times) its reply.
     * [older]: the replay held only the newest turns, and these are the ones before it.
     */
    suspend fun completeHydration(
        turnRunning: Boolean = false,
        older: HistoryCursor? = null,
    ) {
        mutex.withLock {
            val running = turnRunning || heldTurnEnd != null
            uncommitted = false
            if (older != null) buffered = buffered.withoutStatePlan()
            debug {
                "completeHydration: committing buffered messages=${buffered.messages.size}, " +
                    "bufferedStreaming=${buffered.isStreaming}"
            }
            val finalizedMessages = finalizedReplay(buffered.messages, heldTurnEnd != null, turnRunning)
            // A replay that brings no config keeps the attached session's: a gap refill
            // starts after attach already pushed it, and the raw load reply is not mapped.
            // shortcut: a replay that truly clears every option keeps the old ones until the next update.
            val config = if (buffered.hasConfig) buffered else live
            live =
                buffered.copy(
                    epoch = live.epoch,
                    older = older,
                    messages = finalizedMessages,
                    isStreaming = running || finalizedMessages.any { it.isStreaming },
                    title = buffered.title ?: live.title,
                    // A load replay carries no usage update, so keep the last known
                    // context reading instead of dropping it to null.
                    usage = buffered.usage ?: live.usage,
                    nativeConfigOptions = config.nativeConfigOptions,
                    legacyModes = config.legacyModes,
                    legacyModel = config.legacyModel,
                )
            publishLive(loadState = SessionLoadState.READY, error = null)
        }
    }

    suspend fun failHydration(error: String?) {
        mutex.withLock {
            debug { "failHydration: error=${error ?: "unknown"}" }
            _snapshot.value =
                _snapshot.value.copy(
                    loadState = SessionLoadState.FAILED,
                    error = error,
                    isStreaming = false,
                    turnStatus = TurnStatus.UNKNOWN,
                    turnStatusSince = null,
                    turnSettledAt = null,
                )
        }
    }

    /** Publishes [change] of the live state as READY; null leaves everything as it is. */
    internal suspend fun publishChange(change: (RuntimeData, SessionLoadState) -> RuntimeData?) {
        mutex.withLock {
            live = change(live, _snapshot.value.loadState) ?: return
            publishLive(loadState = SessionLoadState.READY, error = null)
        }
    }

    /**
     * Starts a (re)attach. It re-establishes the connection, not the last turn's outcome: the
     * transport that carried it is gone, so a retained FINISHED/ERROR is no longer current
     * evidence and must not be republished as one. Cleared here rather than once attached, so an
     * outcome the gateway reports during the attach (`_ferngeist/turn_result`) stands.
     *
     * Until [settleAttach], a turn end is held rather than applied: the gateway sends it after the
     * updates it ends, but the SDK runs its handler at once while it holds those updates back
     * until the attach reply.
     */
    suspend fun beginAttach() {
        mutex.withLock {
            attaching = true
            catchingUp = false
            heldTurnEnd = null
            dropsRepeatPrompts = null
            historyGap = false
            _snapshot.value = _snapshot.value.copy(dropsRepeatPrompts = null, historyGap = false)
            live =
                live.copy(
                    turnOutcome = TurnStatus.UNKNOWN,
                    turnAnswered = false,
                    turnStartedAt = null,
                    turnFinishedAt = null,
                )
        }
    }

    /**
     * Ends the attach: the turn end it held closes the turn now, after every update the attach
     * replayed. Without one, [turnRunning] is the gateway's word on the turn: false closes it
     * unheard, true reopens it, since the agent still writes its reply. Null, for an attach that
     * never landed, learned nothing: it only gives up on a turn a drop left open. [dropsRepeatPrompts]:
     * the gateway answered for a session it still holds, so it remembers the prompts it delivered.
     * [historyGap]: the attach missed updates it had no way to refill.
     */
    suspend fun settleAttach(
        turnRunning: Boolean?,
        dropsRepeatPrompts: Boolean = false,
        historyGap: Boolean = false,
    ) {
        val end =
            mutex.withLock {
                attaching = false
                catchingUp = false
                this.dropsRepeatPrompts = dropsRepeatPrompts
                this.historyGap = historyGap
                // An idle attach proves no call is still running; an unheard resend close does not.
                // Nor does a failed one, but it stops waiting on a dropped turn, so its calls must not spin on.
                val turnOver = turnRunning == false || (turnRunning == null && live.turnUnresolved)
                if (turnOver && heldTurnEnd == null) {
                    live = live.copy(messages = failUnfinishedToolCalls(live.messages))
                }
                if (turnRunning == true && heldTurnEnd == null) {
                    live.reopened()?.let { reopened ->
                        live = reopened
                        publishLive(loadState = _snapshot.value.loadState, error = _snapshot.value.error)
                    }
                }
                // Settled either way: what the attach learned now speaks for the turn, or nothing will.
                live = live.copy(turnUnresolved = false)
                _snapshot.value =
                    _snapshot.value.copy(
                        messages = live.messages,
                        dropsRepeatPrompts = dropsRepeatPrompts,
                        historyGap = historyGap,
                        turnUnresolved = false,
                    )
                heldTurnEnd.also { heldTurnEnd = null }
            }
        when {
            end != null -> onEvent(end)
            turnRunning == false -> onEvent(AppSessionEvent.TurnEndUnheard)
        }
    }

    /**
     * Applies [event]; [updateSeq] is the gateway's number for the update it came from, if any.
     * [closesPrompt]: [event] ends this client's own prompt, the only end that closes its turn.
     */
    suspend fun onEvent(
        incoming: AppSessionEvent,
        updateSeq: Long? = null,
        closesPrompt: Boolean = false,
    ): AppSessionEvent =
        mutex.withLock {
            val event = incoming.cacheReplyBlob(blobCache, ioDispatcher)
            live =
                live.admitting(event, closesPrompt) ?: return@withLock event.also {
                    debug { "onEvent: ignoring ${summarizeEvent(event)}, this client's prompt is still open" }
                }
            if (attaching && event is AppSessionEvent.TurnComplete) {
                debug { "onEvent: holding ${event.stopReason} until the attach settles" }
                heldTurnEnd = event
                return@withLock event
            }
            val seq = ++eventSeq
            val loadState = _snapshot.value.loadState
            debug {
                "event#$seq state=$loadState type=${event::class.simpleName} " +
                    "summary=${summarizeEvent(event)}"
            }
            if (_snapshot.value.loadState == SessionLoadState.HYDRATING) {
                val open =
                    buffered.messages
                        .lastOrNull()
                        ?.takeIf { it.isStreaming }
                        ?.id
                buffered = reduce(buffered, event, nowMs = null, eventSeq).after(updateSeq).counting(event)
                // The gateway reports a turn that ended while detached ahead of the load reply; keep
                // its reply and duration so the hydrated transcript stamps the turn.
                if (event is AppSessionEvent.TurnComplete) {
                    buffered = buffered.copy(openReplyId = open, turnDurationMs = event.durationMs)
                }
                _snapshot.publishReplayProgress(buffered)
                debug {
                    "event#$seq bufferedApplied messages=${buffered.messages.size} " +
                        "streaming=${buffered.isStreaming}"
                }
                return@withLock event
            }
            if (live.outOfCatchUpOrder(updateSeq, catchingUp)) {
                debug { "onEvent: dropping update $updateSeq out of catch-up order after ${live.lastSeq}" }
                return@withLock event
            }
            live = reduce(live, event, clock(), eventSeq).after(updateSeq).settledBy(event, closesPrompt)
            debug { "event#$seq liveApplied messages=${live.messages.size} streaming=${live.isStreaming}" }
            publishLive(loadState = SessionLoadState.READY, error = null)
            event
        }

    suspend fun onLocalPromptStarted(
        text: String,
        images: List<ChatImageData>,
        files: List<ChatFileData>,
        clientId: String? = null,
        extras: PromptExtras = PromptExtras(),
    ) {
        mutex.withLock {
            if (_snapshot.value.loadState != SessionLoadState.READY) {
                debug { "onLocalPromptStarted ignored: loadState=${_snapshot.value.loadState}" }
                return@withLock
            }

            debug {
                "onLocalPromptStarted textLen=${text.length}, images=${images.size}, " +
                    "audios=${extras.audios.size}, files=${files.size}, links=${extras.resourceLinks.size}"
            }
            val prompt =
                UserContent(userContentBlocks(text, images, files, extras.audios, extras.resourceLinks), clientId)
            val withUser = SessionMessageReducer.appendLocalUserMessage(live.messages, prompt)
            val withAssistantPlaceholder = SessionMessageReducer.startStreaming(withUser)

            live =
                live.copy(
                    messages = withAssistantPlaceholder,
                    isStreaming = true,
                    stoppedAt = null,
                    promptOpen = true,
                    turnAnswered = false,
                    // The new turn has no outcome yet, and the previous turn's unanswered
                    // requests cannot still be pending on it.
                    turnOutcome = TurnStatus.UNKNOWN,
                    pendingPermissions = emptySet(),
                    turnSettled = false,
                    turnStartedAt = TimeSource.Monotonic.markNow(),
                    turnFinishedAt = null,
                )
            publishLive(loadState = SessionLoadState.READY, error = null)
        }
    }

    internal suspend fun onPromptSteered(
        prompt: UserContent,
        injected: Boolean,
    ) {
        mutex.withLock {
            if (_snapshot.value.loadState != SessionLoadState.READY) return@withLock
            // Neither adapter echoes a steered prompt, so this bubble is its only record.
            // A codex startedNewTurn is a turn this client never sees end: no placeholder
            // for it, or it would spin forever.
            val withUser =
                SessionMessageReducer.appendLocalUserMessage(
                    live.messages,
                    prompt,
                    steered = true,
                )
            live =
                live.copy(
                    messages = if (injected) SessionMessageReducer.startStreaming(withUser) else withUser,
                    stoppedAt = null,
                    turnAnswered = false,
                    // A steered prompt starts or continues a turn, so any earlier outcome no
                    // longer describes what this session is doing.
                    turnOutcome = TurnStatus.UNKNOWN,
                    turnSettled = false,
                    turnStartedAt = if (live.isStreaming) live.turnStartedAt else TimeSource.Monotonic.markNow(),
                    turnFinishedAt = null,
                )
            publishLive(loadState = SessionLoadState.READY, error = null)
        }
    }

    /** [clientId]'s local bubble goes too: the chat's queue shows the prompt FAILED for a retry. */
    suspend fun onPromptSendFailed(clientId: String?) {
        mutex.withLock {
            debug { "onPromptSendFailed: finishing local streaming placeholder" }
            // A delivered prompt stays: the stream died after the agent took it, so only its reply was lost.
            val unsent =
                live.messages.filterNot { clientId != null && it.clientId == clientId && !it.deliveryConfirmed }
            live =
                live.copy(
                    messages = failUnfinishedToolCalls(SessionMessageReducer.finishStreaming(unsent)),
                    isStreaming = false,
                    promptOpen = false,
                    // A terminal event that already settled this turn owns the outcome (a
                    // cancelled turn stays cancelled); only a send that failed with no
                    // outcome of its own is an error.
                    turnOutcome = if (live.turnSettled) live.turnOutcome else TurnStatus.ERROR,
                    turnCompletionSequence = if (live.turnSettled) live.turnCompletionSequence else ++eventSeq,
                    pendingPermissions = emptySet(),
                    pendingElicitations = emptyList(),
                    turnSettled = true,
                )
            publishLive(loadState = SessionLoadState.READY, error = null)
        }
    }

    suspend fun onLocalCancel() {
        mutex.withLock {
            debug { "onLocalCancel: finishing local streaming placeholder" }
            live =
                live.copy(
                    messages =
                        failUnfinishedToolCalls(
                            SessionMessageReducer.finishStreaming(live.messages),
                        ),
                    // The turn runs until the agent answers the stop; only then may a prompt follow.
                    isStreaming = live.promptOpen,
                    stoppedAt = live.messages.lastOrNull()?.id,
                    // A cancelled turn is not a completed one; it proves no outcome.
                    turnOutcome = TurnStatus.UNKNOWN,
                    pendingPermissions = emptySet(),
                    pendingElicitations = emptyList(),
                    turnSettled = true,
                )
            publishLive(loadState = SessionLoadState.READY, error = null)
        }
    }

    /** The live state, for saving; immutable, so it is read without blocking any event. */
    internal val state: RuntimeData get() = live

    /** Installs [data] from an earlier process and publishes it; a streaming turn stays streaming. */
    internal suspend fun install(data: RuntimeData) {
        mutex.withLock {
            live = data
            eventSeq = data.turnCompletionSequence
            // What the gateway remembers is learnt by the attach this restore precedes.
            dropsRepeatPrompts = null
            publishLive(loadState = SessionLoadState.READY, error = null)
        }
    }

    /**
     * Where this state left off in the gateway's numbering under [epoch] (any epoch, when null), or
     * null when it follows another or none. A new [epoch] is followed from here, restarting the count.
     */
    suspend fun catchUpFrom(epoch: String?): CatchUpCursor? =
        mutex.withLock {
            val held = live.epoch
            if (epoch != null && held != epoch) live = live.copy(epoch = epoch, lastSeq = 0)
            CatchUpCursor(held ?: return@withLock null, live.lastSeq)
                // A replay that never committed is loaded again, which the gateway resumes.
                .takeIf { !uncommitted && (epoch == null || held == epoch) }
                .also { catchingUp = attaching && it != null }
        }

    companion object {
        private const val TAG = "TSRuntime"
    }

    /**
     * What the session is doing right now: a request awaiting the user outranks the running
     * turn it belongs to, a running turn outranks the last outcome, and with no turn in
     * flight the last outcome stands (or unknown, which claims nothing).
     */
    private val RuntimeData.turnStatus: TurnStatus
        get() =
            when {
                awaitsAttention -> TurnStatus.NEEDS_ATTENTION
                isStreaming -> TurnStatus.WORKING
                else -> turnOutcome
            }

    /** A permission prompt or a session-scoped elicitation is blocking the agent on the user. */
    private val RuntimeData.awaitsAttention: Boolean
        get() = pendingElicitations.isNotEmpty() || pendingPermissions.isNotEmpty()

    /** Any of the session's config, native or legacy. */
    private val RuntimeData.hasConfig: Boolean
        get() = nativeConfigOptions.isNotEmpty() || legacyModes != null || legacyModel != null

    /**
     * Publishes the [live] state to the [_snapshot] StateFlow after resolving the effective
     * config options list.
     *
     * Config resolution via [SessionConfigPolicy.resolveEffectiveOptions] unifies native
     * options with synthetic legacy mode/model options. This ensures the UI always sees a
     * complete set of options regardless of what the agent provides natively.
     *
     * The snapshot's `configOptions` field contains the resolved list; `nativeConfigOptions`
     * stays internal to the runtime.
     */
    private fun publishLive(
        loadState: SessionLoadState,
        error: String?,
    ) {
        live = stampClosedReply(live, wallClock)
        val effectiveConfigOptions =
            SessionConfigPolicy.resolveEffectiveOptions(
                nativeOptions = live.nativeConfigOptions,
                legacyModes = live.legacyModes,
                legacyModel = live.legacyModel,
            )
        _snapshot.value =
            SessionSnapshot(
                sessionId = sessionId,
                loadState = loadState,
                messages = live.messages,
                isStreaming = live.isStreaming,
                usage = live.usage,
                availableCommands = live.availableCommands,
                commandsAdvertised = live.commandsAdvertised,
                configOptions = effectiveConfigOptions,
                title = live.title,
                error = error,
                pendingElicitations = live.pendingElicitations,
                turnStatus = live.turnStatus,
                turnStatusSince =
                    when (live.turnStatus) {
                        TurnStatus.WORKING, TurnStatus.NEEDS_ATTENTION -> live.turnStartedAt
                        TurnStatus.FINISHED -> live.turnFinishedAt
                        else -> null
                    },
                turnSettledAt = live.turnFinishedAt,
                turnCompletionSequence = live.turnCompletionSequence,
                dropsRepeatPrompts = dropsRepeatPrompts,
                historyGap = historyGap,
                turnUnresolved = live.turnUnresolved,
                hasOlderHistory = live.older != null,
            )
        debug {
            // Computed only when logging: `content` joins every reply segment, once per streamed update otherwise.
            val last = live.messages.lastOrNull()
            "publishLive state=$loadState messages=${live.messages.size} streaming=${live.isStreaming} " +
                "lastRole=${last?.role?.name ?: "none"} lastLen=${last?.content?.length ?: 0} " +
                "lastSegments=${last?.segments?.size ?: 0} " +
                "commands=${live.availableCommands.size} configOptions=${effectiveConfigOptions.size}"
        }
    }

    private fun debug(message: () -> String) {
        SessionDebug.d(TAG, sessionId, message)
    }
}

/**
 * This state once [event] arrives, or null when it must not apply: [closesPrompt] closes this
 * client's prompt, and any other turn end leaves an open prompt's turn running.
 */
private fun RuntimeData.admitting(
    event: AppSessionEvent,
    closesPrompt: Boolean,
): RuntimeData? {
    val admitted = if (closesPrompt) copy(promptOpen = false) else this
    return admitted.takeUnless { it.promptOpen && event.endsTurn() }
}

/** The turn bookkeeping [event] moves once [reduce] applied it; [closesPrompt] as in [SessionRuntime.onEvent]. */
private fun RuntimeData.settledBy(
    event: AppSessionEvent,
    closesPrompt: Boolean,
): RuntimeData =
    when {
        // A reply closed by a reattach ended while this client was away; stamping it now would
        // time the outage, not the turn, so it gets no time at all.
        event.endsUnheard() -> {
            copy(
                openReplyId = null,
                turnStartedAt = null,
                turnFinishedAt = null,
                // Only a dropped stream leaves the turn open; an attach's unheard close settles it.
                turnUnresolved = event is AppSessionEvent.TurnComplete,
            )
        }

        event is AppSessionEvent.TurnComplete -> {
            copy(
                turnDurationMs = event.durationMs,
                turnFinishedAt =
                    TimeSource.Monotonic.markNow().takeIf {
                        event.confirmed && event.stopReason.hasConfirmedSettlement()
                    },
                turnAnswered = turnAnswered || closesPrompt,
                turnUnresolved = false,
            )
        }

        turnAnswered && isStreaming -> {
            copy(
                messages = SessionMessageReducer.finishStreaming(messages),
                isStreaming = false,
            )
        }

        else -> {
            this
        }
    }

/** A turn end that says nothing of how the turn went; a dropped stream's agent may still be running it. */
internal fun AppSessionEvent.endsUnheard(): Boolean =
    this is AppSessionEvent.TurnEndUnheard ||
        (this as? AppSessionEvent.TurnComplete)?.stopReason == AppSessionEvent.STOP_REASON_DROPPED

private fun String.hasConfirmedSettlement(): Boolean =
    this == AppSessionEvent.STOP_REASON_CANCELLED || turnOutcomeFor(this) != TurnStatus.UNKNOWN
