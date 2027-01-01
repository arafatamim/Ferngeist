package com.tamimarafat.ferngeist.acp.bridge.session

import android.os.SystemClock
import com.agentclientprotocol.model.ContentBlock
import com.agentclientprotocol.model.MaybeUndefined
import com.agentclientprotocol.model.PlanEntry
import com.agentclientprotocol.model.ToolCallContent
import com.agentclientprotocol.model.ToolCallStatus
import com.agentclientprotocol.model.ToolKind
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpConnection
import com.tamimarafat.ferngeist.core.model.CachedBlob
import com.tamimarafat.ferngeist.core.model.ChatFileData
import com.tamimarafat.ferngeist.core.model.ChatImageData
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.ChatNotice
import com.tamimarafat.ferngeist.core.model.PromptExtras
import com.tamimarafat.ferngeist.core.model.SessionHint
import com.tamimarafat.ferngeist.core.model.SessionHintProvider
import com.tamimarafat.ferngeist.core.model.SteerOutcome
import com.tamimarafat.ferngeist.core.model.blob.EmbeddedBlobStore
import com.tamimarafat.ferngeist.core.model.content
import com.tamimarafat.ferngeist.core.model.content.userContentBlocks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import com.agentclientprotocol.model.ToolCallLocation as AcpToolCallLocation

/**
 * How many events [SessionBridge.events] replays to a collector that attaches late.
 * The stream has no app-level consumer, so the tail only needs to cover the turn(s) in
 * flight — a few update events and their terminal event — not a whole session history.
 */
private const val EVENT_REPLAY_TAIL = 8

/** A runtime timed on this device's monotonic clock, as every live chat's is. */
internal fun deviceRuntime(
    sessionId: String,
    blobCache: EmbeddedBlobStore? = null,
): SessionRuntime =
    SessionRuntime(
        sessionId = sessionId,
        clock = { runCatching { SystemClock.elapsedRealtime() }.getOrNull() },
        blobCache = blobCache,
    )

/**
 * SessionBridge is the UI-facing handle to a single ACP session, implementing [SessionPort].
 *
 * It owns a [SessionRuntime] (the runtime) and forwards user actions to the
 * [AcpConnection]. Events from the SDK are fed into the runtime via [emitEvent],
 * which also forwards them to the [events] stream and to the narrow
 * [modelSelectionEvents] flow.
 *
 * ## Interface contract
 * SessionBridge implements [SessionPort] so the chat layer never imports the concrete
 * type. Methods that are NOT on [SessionPort] — [emitEvent], [beginHydration],
 * [completeHydration], [failHydration], [markReady] — are called exclusively by
 * [AcpConnection] (which retains a [SessionBridge] reference internally).
 *
 * ## Lifecycle
 * An internal event scope CoroutineScope backs [startTurn]: a prompt turn must outlive
 * the screen that started it, so it runs on that scope rather than the caller's. The
 * scope is cancelled in [close], which is called by [AcpSessionRegistry.clearSession] or
 * [AcpSessionRegistry.clearAll] when the session is torn down.
 */
class SessionBridge(
    override val sessionId: String,
    private val connectionManager: AcpConnection?,
    /** The chat's state, which outlives this bridge's connection when the hub owns it. */
    internal val runtime: SessionRuntime = deviceRuntime(sessionId),
    defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** Sent with the first prompt that is not a slash command, unless the session's system prompt has it. */
    private val hintProvider: SessionHintProvider? = null,
) : SessionPort {
    override val snapshot: StateFlow<SessionSnapshot> = runtime.snapshot

    // Event stream for an observer that needs updates as they are emitted. Reply blobs have
    // already been moved to the cache so this replay cannot retain their base64. No app
    // code collects it — the chat UI renders from [snapshot] — so the replay tail is kept
    // short instead of the 5000 entries it used to retain: a live session held every
    // assistant message, tool-call payload and plan it had ever seen alive for readers that
    // no longer exist. Only the tail is replayed to a late collector.
    private val _events =
        MutableSharedFlow<AppSessionEvent>(
            replay = EVENT_REPLAY_TAIL,
            extraBufferCapacity = 2048,
        )
    val events: SharedFlow<AppSessionEvent> = _events.asSharedFlow()

    private val _modelSelectionEvents =
        MutableSharedFlow<AppSessionEvent.ModelSelectionConfirmed>(
            replay = 1,
            extraBufferCapacity = 1,
        )

    /**
     * Narrow, purpose-built flow of [AppSessionEvent.ModelSelectionConfirmed] events, exposed
     * via [SessionPort.modelSelectionEvents] so consumers can react to model changes without
     * importing the concrete bridge type. Fed by an explicit type check in [emitEvent]; only
     * this event type is retained.
     */
    override val modelSelectionEvents: SharedFlow<AppSessionEvent.ModelSelectionConfirmed> =
        _modelSelectionEvents.asSharedFlow()

    private val eventScope = CoroutineScope(SupervisorJob() + defaultDispatcher)

    private val traceTag = "TSBridge"

    /**
     * Feeds a session event into the runtime reducer and then emits it to observers;
     * [updateSeq] is the gateway's number for the update it came from, if any.
     *
     * Ordering matters: runtime state is updated before observers see the event.
     */
    suspend fun emitEvent(
        event: AppSessionEvent,
        updateSeq: Long? = null,
        closesPrompt: Boolean = false,
    ) {
        debug { "emitEvent type=${event::class.simpleName}" }
        if (event is AppSessionEvent.ReplayTotal) {
            // Outside a replay there is nothing to discard or count.
            if (snapshot.value.loadState == SessionLoadState.HYDRATING) {
                if (event.discardsEarlier) runtime.beginHydration()
                runtime.onEvent(event)
            }
            return
        }
        val processed = runtime.onEvent(event, updateSeq, closesPrompt)
        _events.emit(processed)
        if (processed is AppSessionEvent.ModelSelectionConfirmed) {
            _modelSelectionEvents.emit(processed)
        }
    }

    /**
     * Launches a prompt turn on the bridge's own [eventScope] so the turn survives
     * cancellation of its caller. A chat screen's `viewModelScope` is cancelled when
     * the user navigates away; collecting the prompt there would make the SDK send a
     * `$/cancelRequest`, aborting the agent mid-turn and leaving the transcript with
     * no terminal event. A turn dies with its session, not with the screen.
     */
    internal fun startTurn(block: suspend () -> Unit): Deferred<Unit> = eventScope.async { block() }

    /** Cancels the turn in flight, if any, keeping the bridge usable for the next attach. */
    internal fun interruptTurn() {
        eventScope.coroutineContext.cancelChildren()
    }

    /**
     * Sends a prompt to the server while updating local state optimistically.
     *
     * The runtime is updated first so the UI shows the outgoing message immediately.
     * If the transport call fails, the runtime is informed so it can rollback state.
     */
    override suspend fun sendPrompt(
        text: String,
        images: List<ChatImageData>,
        files: List<ChatFileData>,
        clientId: String?,
        extras: PromptExtras,
    ) {
        // A slash command must reach the agent exactly as typed, so the hint waits for the first
        // prose prompt. The optimistic message below is a user message: read this before it.
        val hintDue =
            !text.startsWith('/') &&
                snapshot.value.messages.none { it.role == ChatMessage.Role.USER && !it.content.startsWith('/') }
        runtime.onLocalPromptStarted(
            text,
            images,
            files,
            clientId = clientId,
            extras = extras,
        )
        // The hint is agent context, not the user's optimistic bubble: only the wire carries it. An
        // agent that takes a system prompt already has it from the session's setup.
        val hintInPrompt = hintDue && connectionManager?.hintSystemPrompt() == null
        val hint = if (hintInPrompt) hintProvider?.hint?.let { SessionHint.wrap(it) } else null
        val blocks =
            buildList {
                hint?.let { add(ContentBlock.Text(it)) }
                addAll(userContentBlocks(text, images, files, extras.audios, extras.resourceLinks))
            }
        sendWithRollback(blocks, clientId)
    }

    /**
     * Sends [blocks] through the connection manager; on any failure rolls back the
     * optimistic message and rethrows so the caller can surface the error.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun sendWithRollback(
        blocks: List<ContentBlock>,
        clientId: String?,
    ) {
        try {
            connectionManager?.sessions?.sendSessionMessage(
                sessionId = sessionId,
                blocks = blocks,
                clientId = clientId,
            )
        } catch (e: CancellationException) {
            // Propagate structured cancellation without swallowing; the coroutine's
            // parent will handle it and the streaming placeholder remains cancellable.
            throw e
        } catch (e: Exception) {
            // Any transport, SDK, or protocol error (IOException, IllegalStateException,
            // RuntimeException from JSON/codec, etc.) must roll back the optimistic
            // bubble and clear the streaming flag, otherwise the loading indicator
            // lingers forever on a failed turn.
            runtime.onPromptSendFailed(clientId)
            throw e
        }
    }

    /**
     * Requests a streaming cancel on the transport and updates local state.
     */
    override suspend fun steer(
        text: String,
        images: List<ChatImageData>,
        files: List<ChatFileData>,
        clientId: String?,
        extras: PromptExtras,
    ): SteerOutcome {
        val outcome =
            connectionManager?.sessions?.steerSession(
                sessionId = sessionId,
                content = text,
                images = images,
                files = files,
                extras = extras,
            ) ?: SteerOutcome.NOT_CONSUMED
        if (outcome == SteerOutcome.INJECTED || outcome == SteerOutcome.STARTED_NEW_TURN) {
            runtime.onPromptSteered(
                UserContent(userContentBlocks(text, images, files, extras.audios, extras.resourceLinks), clientId),
                injected = outcome == SteerOutcome.INJECTED,
            )
        }
        return outcome
    }

    override suspend fun cancel(): Boolean {
        // Nothing was asked of the agent without an attached session, so the turn is not stopping.
        val sent = connectionManager?.sessions?.cancelSession(sessionId) == true
        if (sent) runtime.onLocalCancel()
        return sent
    }

    /**
     * Updates a configuration option on the session.
     *
     * This method delegates all routing logic to [SessionConfigPolicy.mapToDispatchAction],
     * which decides whether the option is a legacy mode, legacy model, or native config, and
     * returns the corresponding RPC call and optimistic event to emit.
     *
     * The previous implementation contained a 30-line when-branch directly handling the three
     * cases. Extracting this into the policy centralizes config compatibility logic and reduces
     * branching in the bridge.
     */
    override suspend fun setConfigOption(
        optionId: String,
        value: SessionConfigValue,
    ) {
        val option = snapshot.value.configOptions.firstOrNull { it.id == optionId }
        val action = SessionConfigPolicy.mapToDispatchAction(option, value) ?: return
        when (action) {
            is SessionConfigPolicy.DispatchAction.SetLegacyMode -> {
                connectionManager?.sessions?.setSessionMode(sessionId, action.modeId)
                runtime.onEvent(action.event)
            }

            is SessionConfigPolicy.DispatchAction.SetLegacyModel -> {
                connectionManager?.sessions?.setSessionModel(sessionId, action.modelId)
                runtime.onEvent(action.event)
            }

            is SessionConfigPolicy.DispatchAction.SetNativeConfig -> {
                connectionManager?.sessions?.setSessionConfigOption(sessionId, action.optionId, action.value)
                runtime.onEvent(action.event)
            }
        }
    }

    override suspend fun grantPermission(
        toolCallId: String,
        optionId: String,
    ) {
        connectionManager?.sessions?.respondPermissionSelected(sessionId, toolCallId, optionId)
    }

    /** Declines a permission prompt for a tool call. */
    override suspend fun denyPermission(toolCallId: String) {
        connectionManager?.sessions?.respondPermissionCancelled(sessionId, toolCallId)
    }

    override suspend fun submitElicitation(
        key: String,
        values: Map<String, com.tamimarafat.ferngeist.core.model.ChatElicitationValue>,
    ) {
        connectionManager?.sessions?.submitElicitation(sessionId, key, values)
    }

    override suspend fun declineElicitation(key: String) {
        connectionManager?.sessions?.declineElicitation(sessionId, key)
    }

    override suspend fun cancelElicitation(key: String) {
        connectionManager?.sessions?.cancelElicitation(sessionId, key)
    }

    /**
     * Cancels the internal [eventScope], killing in-flight prompt turns. Called by
     * [AcpSessionRegistry] when the session is removed. After close, nothing more is
     * emitted through [modelSelectionEvents].
     */
    fun close() {
        eventScope.cancel()
    }

    /** Emits a debug log entry if logging is available. */
    private fun debug(message: () -> String) {
        SessionDebug.d(traceTag, sessionId, message)
    }
}

sealed interface AppSessionEvent {
    companion object {
        /** Local stop reason for a turn the user cancelled whose stream died before the agent's reply. */
        const val STOP_REASON_CANCELLED = "cancelled"

        /**
         * Local stop reason for a prompt stream cut off under the client (transport reset, teardown)
         * with no cancel asked for: the agent may still be running it, so it claims no outcome.
         */
        const val STOP_REASON_DROPPED = "dropped"

        /** Local stop reason for a prompt stream that failed before reporting a reply. */
        const val STOP_REASON_FAILED = "error"
    }

    data class UserMessage(
        val contentBlocks: List<ContentBlock>,
        val append: Boolean = false,
        val timestampMs: Long? = null,
        val messageId: String? = null,
        /** The client's id for the prompt this echoes, when the gateway tagged it. */
        val clientId: String? = null,
    ) : AppSessionEvent

    /** One reply chunk, preserved without flattening attachments into prose. */
    data class AgentMessage(
        val contentBlock: ContentBlock,
        val timestampMs: Long? = null,
        val messageId: String? = null,
        val cachedBlob: CachedBlob? = null,
    ) : AppSessionEvent

    data class AgentThought(
        val contentBlock: ContentBlock,
        val timestampMs: Long? = null,
    ) : AppSessionEvent

    data class ToolCallStarted(
        val toolCallId: String,
        val title: String,
        val kind: ToolKind?,
        val status: ToolCallStatus?,
        val content: List<ToolCallContent>? = null,
        val rawInput: JsonElement? = null,
        val locations: List<AcpToolCallLocation>? = null,
    ) : AppSessionEvent

    data class ToolCallUpdated(
        val toolCallId: String,
        val status: ToolCallStatus?,
        val title: String?,
        val kind: ToolKind?,
        val content: List<ToolCallContent>? = null,
        val rawInput: JsonElement? = null,
        val rawOutput: JsonElement? = null,
        val locations: List<AcpToolCallLocation>? = null,
    ) : AppSessionEvent

    data class ToolPermissionRequested(
        val toolCallId: String,
        val requestId: String,
        val title: String?,
        val options: List<SessionPermissionOption>,
    ) : AppSessionEvent

    data class ToolPermissionResolved(
        val toolCallId: String,
    ) : AppSessionEvent

    data class ElicitationRequested(
        val request: com.tamimarafat.ferngeist.core.model.ChatElicitationRequest,
    ) : AppSessionEvent

    data class ElicitationResolved(
        val key: String,
    ) : AppSessionEvent

    data class ElicitationCompleted(
        val elicitationId: String,
    ) : AppSessionEvent

    data class ModeChanged(
        val modeId: String,
    ) : AppSessionEvent

    data class ModesUpdated(
        val modes: List<SessionMode>,
        val currentModeId: String? = null,
    ) : AppSessionEvent

    data class ConfigOptionsUpdated(
        val options: List<SessionConfigOption>,
    ) : AppSessionEvent

    data class ConfigOptionValueChanged(
        val optionId: String,
        val value: SessionConfigValue,
    ) : AppSessionEvent

    data class LegacyModelOptionsUpdated(
        val choices: List<SessionConfigChoice>,
        val currentModelId: String? = null,
    ) : AppSessionEvent

    data class ModelSelectionConfirmed(
        val modelId: String?,
    ) : AppSessionEvent

    data class PlanUpdated(
        val entries: List<PlanEntry>,
        val timestampMs: Long? = null,
    ) : AppSessionEvent

    data class UsageUpdated(
        val promptTokens: Long? = null,
        val completionTokens: Long? = null,
        val totalTokens: Long? = null,
        val cachedReadTokens: Long? = null,
        val contextWindowTokens: Long? = null,
        val costAmount: Double? = null,
        val costCurrency: String? = null,
    ) : AppSessionEvent

    data class CommandsUpdated(
        val commands: List<CommandInfo>,
    ) : AppSessionEvent

    data class SessionInfoUpdated(
        val title: String?,
        val updatedAt: String?,
    ) : AppSessionEvent

    /**
     * The turn ended where this client could not hear how (a load replays no turn end, a resume
     * or catch-up reports none): closes it with no outcome.
     */
    data object TurnEndUnheard : AppSessionEvent

    /**
     * The prompt [clientId] names reached the agent: its reply arrived, or the gateway refused a
     * repeat of it. Emitted before the turn end it proves, so whoever waits for that end sees it.
     */
    data class PromptDelivered(
        val clientId: String,
    ) : AppSessionEvent

    /**
     * The turn's terminal event: normally the agent's reply, whose [stopReason] is the ACP
     * reason, or a synthetic end when the prompt stream died without one
     * ([STOP_REASON_CANCELLED] for a cancelled turn, [STOP_REASON_DROPPED] for a stream cut off
     * under the client, [STOP_REASON_FAILED] for a stream that failed). No synthetic reason is a
     * successful completion.
     */
    data class TurnComplete(
        val stopReason: String,
        /** How long the gateway saw the turn run, when it says; the phone may hear the end late. */
        val durationMs: Long? = null,
        val confirmed: Boolean = true,
    ) : AppSessionEvent

    /** An agent notice, kept in the transcript where it arrived. */
    data class Notice(
        val notice: ChatNotice,
    ) : AppSessionEvent

    /** A patch to compaction [compactionId]: an undefined field keeps its value, null clears it. */
    data class CompactionUpdated(
        val compactionId: String,
        val status: String,
        val summary: MaybeUndefined<List<ContentBlock>> = MaybeUndefined.Undefined,
        val error: MaybeUndefined<String> = MaybeUndefined.Undefined,
    ) : AppSessionEvent

    /** One more block of compaction [compactionId]'s summary. */
    data class CompactionSummaryAppended(
        val compactionId: String,
        val content: ContentBlock,
    ) : AppSessionEvent

    /**
     * The gateway says how many [updates] the running replay still brings. [discardsEarlier]: it
     * cut a tail load short, and every update sent so far is discarded.
     */
    data class ReplayTotal(
        val updates: Int?,
        val discardsEarlier: Boolean,
    ) : AppSessionEvent

    data class Unknown(
        val raw: String,
    ) : AppSessionEvent
}

@Serializable
data class SessionMode(
    val id: String,
    val name: String,
    val description: String? = null,
)

data class SessionPermissionOption(
    val id: String,
    val label: String,
    val kind: String? = null,
)

internal val AppSessionEvent.UserMessage.text: String
    get() = contentBlocks.filterIsInstance<ContentBlock.Text>().joinToString("") { it.text }

internal val AppSessionEvent.AgentMessage.text: String
    get() = (contentBlock as? ContentBlock.Text)?.text.orEmpty()
