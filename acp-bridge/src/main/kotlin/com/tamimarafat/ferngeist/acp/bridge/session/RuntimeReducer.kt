package com.tamimarafat.ferngeist.acp.bridge.session

import com.tamimarafat.ferngeist.acp.bridge.session.AppSessionEvent.CommandsUpdated
import com.tamimarafat.ferngeist.acp.bridge.session.AppSessionEvent.ConfigOptionValueChanged
import com.tamimarafat.ferngeist.acp.bridge.session.AppSessionEvent.LegacyModelOptionsUpdated
import com.tamimarafat.ferngeist.acp.bridge.session.AppSessionEvent.ModelSelectionConfirmed
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.TurnTiming
import com.tamimarafat.ferngeist.core.model.isSeam

/**
 * Pure function that reduces an event onto the current state.
 *
 * Message list changes are delegated to [SessionMessageReducer.handleEvent].
 * Side-field updates (usage, commands, config options, legacy mode/model) are handled
 * directly here. The branching is straightforward: each event type updates exactly one
 * field or a small related group.
 *
 * Config option values go through [SessionConfigPolicy.applyValueChange], which owns origin handling.
 */
internal fun reduce(
    current: RuntimeData,
    event: AppSessionEvent,
    nowMs: Long?,
    eventSeq: Long,
): RuntimeData {
    val transcript = reduceTranscript(current, event, nowMs)
    val fields = applySideFieldUpdates(current, event)

    val endsTurn = event.endsTurn()
    // Only the trailing bubble can be mid-stream: finishStreaming clears the flag on
    // every message it closes, and a new streaming bubble is always appended last.
    // A full scan is O(messages) and this runs per event.
    val derivedStreaming =
        (current.isStreaming && !endsTurn) || transcript.messages.lastOrNull()?.isStreaming == true
    return current.copy(
        messages = transcript.messages,
        toolCallIndex = transcript.toolCallIndex,
        isStreaming = derivedStreaming,
        usage = fields.usage,
        availableCommands = fields.availableCommands,
        commandsAdvertised = fields.commandsAdvertised,
        nativeConfigOptions = fields.nativeConfigOptions,
        legacyModes = fields.legacyModes,
        legacyModel = fields.legacyModel,
        title = fields.title,
        // A turn that has ended cannot still be waiting on the user: a request it left
        // behind is unanswerable, so it must not keep the session in attention across a
        // reconnect (the agent may never send its resolve event after a drop). Clearing on
        // a turn end only - not on a load replay's close - keeps a request the agent
        // raises while a load runs answerable.
        pendingElicitations =
            if (event is AppSessionEvent.TurnComplete) {
                emptyList()
            } else {
                applyElicitationUpdate(current.pendingElicitations, event)
            },
        pendingPermissions =
            if (event is AppSessionEvent.TurnComplete) {
                emptySet()
            } else {
                pendingPermissionsAfter(current.pendingPermissions, event)
            },
        turnOutcome = turnOutcomeAfter(current.turnOutcome, event, current.isStreaming),
        turnSettled = current.turnSettled || event is AppSessionEvent.TurnComplete,
        turnCompletionSequence =
            if (event is AppSessionEvent.TurnComplete) eventSeq else current.turnCompletionSequence,
    )
}

/** TurnComplete / TurnEndUnheard end the streaming turn. */
internal fun AppSessionEvent.endsTurn(): Boolean =
    this is AppSessionEvent.TurnComplete || this is AppSessionEvent.TurnEndUnheard

/** Folds one event into the transcript: a stop's tail, the reducer, and the turn-close fold. */
private fun reduceTranscript(
    current: RuntimeData,
    event: AppSessionEvent,
    nowMs: Long?,
): ReducerResult {
    // Text arriving after a stop would otherwise land in the stopped reply, and its
    // turn-close fold would glue it onto that reply's last sentence.
    val stoppedReply = current.messages.lastOrNull()?.takeIf { it.id == current.stoppedAt }
    val opensReply =
        stoppedReply?.segments?.isNotEmpty() == true &&
            (
                event is AppSessionEvent.AgentMessage ||
                    event is AppSessionEvent.AgentThought ||
                    event is AppSessionEvent.PlanUpdated
            )
    val opened = if (opensReply) SessionMessageReducer.startStreaming(current.messages) else current.messages

    // TurnEndUnheard only flips isStreaming; everything else goes through the reducer,
    // which owns both the message list and the tool-call index
    val fromReducer =
        when (event) {
            is AppSessionEvent.TurnEndUnheard -> null
            else -> SessionMessageReducer.handleEvent(opened, current.toolCallIndex, event, nowMs)
        }
    val reducedEvent = fromReducer ?: ReducerResult(opened, current.toolCallIndex)
    val reduced =
        if (event is AppSessionEvent.TurnComplete && event.stopReason == "cancelled") {
            markCancelled(reducedEvent)
        } else {
            reducedEvent
        }
    if (fromReducer == null || current.stoppedAt != null) {
        // ponytail: re-folds the trailing reply per late event; fine for a stop's short tail.
        return reduced.copy(messages = SessionMessageReducer.finishStreaming(reduced.messages))
    }
    return reduced
}

private fun markCancelled(result: ReducerResult): ReducerResult {
    val index = result.messages.indexOfLast { it.role == ChatMessage.Role.ASSISTANT }
    val promptIndex = result.messages.indexOfLast { it.role == ChatMessage.Role.USER }
    if (index <= promptIndex) return result
    return result.copy(
        messages =
            result.messages.toMutableList().apply {
                val reply = this[index]
                val timedIndex = (index downTo promptIndex + 1).firstOrNull { this[it].turn != null }
                val timing = timedIndex?.let { this[it].turn }
                if (timedIndex != null && timedIndex != index) {
                    this[timedIndex] = this[timedIndex].copy(turn = null)
                }
                this[index] = reply.copy(cancelled = true, turn = timing?.copy(cancelled = true))
            },
    )
}

/**
 * Applies side-field updates (usage, commands, config options, legacy mode/model)
 * for a single event. Returns the new field values; unchanged fields carry through.
 */
private fun applySideFieldUpdates(
    current: RuntimeData,
    event: AppSessionEvent,
): SideFields {
    val fields =
        SideFields(
            usage = current.usage,
            availableCommands = current.availableCommands,
            commandsAdvertised = current.commandsAdvertised,
            nativeConfigOptions = current.nativeConfigOptions,
            legacyModes = current.legacyModes,
            legacyModel = current.legacyModel,
            title = current.title,
        )
    return when (event) {
        is AppSessionEvent.UsageUpdated -> fields.copy(usage = mapUsage(event))
        is CommandsUpdated -> fields.copy(availableCommands = event.commands, commandsAdvertised = true)
        is AppSessionEvent.ModeChanged -> fields.withMode(event.modeId)
        is AppSessionEvent.ModesUpdated -> fields.copy(legacyModes = mapModes(event, fields.legacyModes))
        is AppSessionEvent.ConfigOptionsUpdated -> fields.copy(nativeConfigOptions = event.options)
        is ConfigOptionValueChanged -> fields.withConfigValue(event)
        is LegacyModelOptionsUpdated -> fields.copy(legacyModel = mapLegacyModel(event))
        is ModelSelectionConfirmed -> fields.withModel(event.modelId)
        is AppSessionEvent.SessionInfoUpdated -> fields.copy(title = event.title ?: fields.title)
        else -> fields
    }
}

private fun SideFields.withMode(modeId: String): SideFields =
    copy(legacyModes = confirmModeChanged(legacyModes, modeId))

private fun SideFields.withConfigValue(event: AppSessionEvent.ConfigOptionValueChanged): SideFields =
    copy(nativeConfigOptions = applyConfigValueChange(nativeConfigOptions, event))

private fun SideFields.withModel(modelId: String?): SideFields =
    copy(legacyModel = confirmModelSelection(legacyModel, modelId))

/**
 * Every path that closes a reply (turn end, cancel, a failed send, a steer, a new prompt)
 * publishes, so stamping there catches them all without each one knowing about time. The turn
 * runs from its prompt's send; replayed history never streams here, so it is never stamped.
 * The gateway's duration wins over the wall clock: a dozing phone hears the end late.
 */
internal fun stampClosedReply(
    data: RuntimeData,
    wallClock: () -> Long,
): RuntimeData {
    val messages = data.messages
    val index = data.openReplyId?.let { id -> messages.indexOfLast { it.id == id } } ?: -1
    val reply =
        messages.getOrNull(index)?.takeIf {
            !it.isStreaming && it.turn == null && !data.closedMidTurn(messages.getOrNull(index + 1))
        }
    val prompt = messages.subList(0, index.coerceAtLeast(0)).lastOrNull { it.role == ChatMessage.Role.USER }
    val stamped =
        if (reply != null && prompt != null) {
            val finishedAt = data.turnDurationMs?.let { prompt.createdAt + it } ?: wallClock()
            data.copy(
                messages =
                    messages.toMutableList().apply {
                        this[index] = reply.copy(turn = TurnTiming(prompt.createdAt, finishedAt, reply.cancelled))
                    },
            )
        } else {
            data
        }
    return stamped.copy(turnDurationMs = null, openReplyId = stamped.openReplyNow())
}

/**
 * A reply followed by another assistant message closed mid-turn (a new ACP message id); the
 * turn's timing belongs on the message that ends it. So did one a seam closed, while the
 * turn still runs.
 */
private fun RuntimeData.closedMidTurn(next: ChatMessage?): Boolean =
    next?.role == ChatMessage.Role.ASSISTANT || (next?.isSeam == true && isStreaming)

/** The reply whose close is still to be stamped. */
private fun RuntimeData.openReplyNow(): String? {
    val last = messages.lastOrNull()
    return when {
        last?.isStreaming == true -> last.id

        // Still the turn's last reply until text follows the seam, or the turn ends.
        isStreaming && last?.isSeam == true -> openReplyId

        else -> null
    }
}

private data class SideFields(
    val usage: SessionUsage?,
    val availableCommands: List<CommandInfo>,
    val commandsAdvertised: Boolean,
    val nativeConfigOptions: List<SessionConfigOption>,
    val legacyModes: LegacyModeState?,
    val legacyModel: LegacyModelState?,
    val title: String?,
)
