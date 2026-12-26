package com.tamimarafat.ferngeist.acp.bridge.session

import com.agentclientprotocol.model.ContentBlock
import com.agentclientprotocol.model.PlanEntry
import com.agentclientprotocol.model.ToolCallContent
import com.agentclientprotocol.model.ToolCallStatus
import com.agentclientprotocol.model.ToolKind
import com.tamimarafat.ferngeist.core.model.AcpPermissionOption
import com.tamimarafat.ferngeist.core.model.AssistantSegment
import com.tamimarafat.ferngeist.core.model.CachedBlob
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.ToolCallDisplay
import com.tamimarafat.ferngeist.core.model.content
import com.tamimarafat.ferngeist.core.model.content.chatResourceLink
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.mutate
import kotlinx.collections.immutable.toPersistentList
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Location of a tool call segment inside the message list.
 *
 * Together with a [Map] keyed by `toolCallId`, this gives O(1) lookup for tool
 * call updates/permissions instead of the O(messages × segments) scan the
 * reducer used to do.
 */
@Serializable
data class ToolCallLocation(
    val messageIndex: Int,
    val segmentIndex: Int,
)

/** One streamed piece of a given kind, appended as its own segment. */
private data class TextChunk(
    val kind: AssistantSegment.Kind,
    val block: ContentBlock,
    val messageId: String?,
    val cachedBlob: CachedBlob? = null,
)

private fun AppSessionEvent.UserMessage.content() = UserContent(contentBlocks, clientId, messageId)

/** Block type selects presentation; the original block remains the only payload. */
private fun AppSessionEvent.AgentMessage.chunk() =
    TextChunk(
        kind =
            when {
                contentBlock is ContentBlock.Text -> AssistantSegment.Kind.MESSAGE
                contentBlock.chatResourceLink() != null -> AssistantSegment.Kind.RESOURCE_LINK
                else -> AssistantSegment.Kind.CONTENT
            },
        block = contentBlock,
        messageId = messageId,
        cachedBlob = cachedBlob,
    )

/**
 * Result of reducing a single event: the updated message list plus the
 * (mostly unchanged) tool call index. Sub-handlers that don't touch tool
 * calls return the same index they were given; sub-handlers that do
 * ([upsertToolCall], [updateToolCall], [updateToolCallPermission],
 * [clearToolCallPermission]) return a precisely updated copy.
 */

data class ReducerResult(
    val messages: List<ChatMessage>,
    val toolCallIndex: Map<String, ToolCallLocation>,
)

object SessionMessageReducer {
    fun handleEvent(
        messages: List<ChatMessage>,
        toolCallIndex: Map<String, ToolCallLocation>,
        event: AppSessionEvent,
        // Stamps new segments; null while hydrating, since a replay's arrival time means nothing.
        nowMs: Long? = null,
    ): ReducerResult =
        when (event) {
            is AppSessionEvent.UserMessage ->
                ReducerResult(
                    messages =
                        appendUserText(
                            messages,
                            event.content(),
                            event.append,
                            event.timestampMs,
                        ),
                    toolCallIndex = toolCallIndex,
                )
            is AppSessionEvent.AgentMessage ->
                appendText(
                    messages,
                    toolCallIndex,
                    event.chunk(),
                    event.timestampMs,
                    nowMs,
                )
            // No id: reasoning always continues the bubble. Agents give each thought its own id,
            // and splitting on it scatters one activity group across a bubble per thought.
            is AppSessionEvent.AgentThought ->
                appendText(
                    messages,
                    toolCallIndex,
                    TextChunk(AssistantSegment.Kind.THOUGHT, event.contentBlock, messageId = null),
                    event.timestampMs,
                    nowMs,
                )
            is AppSessionEvent.ToolCallStarted ->
                upsertToolCall(messages, toolCallIndex, event, nowMs)
            is AppSessionEvent.ToolCallUpdated ->
                updateToolCall(messages, toolCallIndex, event, nowMs)
            is AppSessionEvent.ToolPermissionRequested ->
                updateToolCallPermission(messages, toolCallIndex, event)
            is AppSessionEvent.ToolPermissionResolved ->
                clearToolCallPermission(messages, toolCallIndex, event.toolCallId)
            is AppSessionEvent.PlanUpdated ->
                ReducerResult(
                    messages = updatePlan(messages, event.entries, event.timestampMs, nowMs),
                    toolCallIndex = toolCallIndex,
                )
            is AppSessionEvent.TurnComplete ->
                ReducerResult(messages = closeTurn(messages, event), toolCallIndex = toolCallIndex)
            is AppSessionEvent.PromptDelivered ->
                ReducerResult(messages = messages.confirmingDelivery(event.clientId), toolCallIndex = toolCallIndex)
            else ->
                ReducerResult(messages = messages, toolCallIndex = toolCallIndex)
        }

    /**
     * Reopens the reply a turn the gateway still runs goes on writing: the trailing assistant
     * message, which the drop or the load closed, or a new one after the user's prompt.
     */
    fun reopenTrailingReply(messages: List<ChatMessage>): List<ChatMessage> {
        val last = messages.lastOrNull()
        if (last?.role != ChatMessage.Role.ASSISTANT) return startStreaming(messages)
        return messages.dropLast(1) + last.copy(isStreaming = true)
    }

    fun startStreaming(messages: List<ChatMessage>): List<ChatMessage> {
        // Idempotent: avoid stacking placeholder bubbles when called repeatedly
        if (messages.isNotEmpty() &&
            messages.last().role == ChatMessage.Role.ASSISTANT &&
            messages.last().isStreaming
        ) {
            return messages
        }

        val streamingMessage =
            ChatMessage(
                id = UUID.randomUUID().toString(),
                role = ChatMessage.Role.ASSISTANT,
                isStreaming = true,
            )
        return messages + streamingMessage
    }

    /**
     * [steered] is a prompt pushed into the running turn: the reply so far closes, keeping
     * its running tool calls as they are, so the rest of the turn streams below the prompt.
     */
    internal fun appendLocalUserMessage(
        messages: List<ChatMessage>,
        prompt: UserContent,
        steered: Boolean = false,
    ): List<ChatMessage> {
        // Optimistic insertion: the UI gets an immediate user bubble before the server round-trip
        if (prompt.blocks.isEmpty()) return messages
        // A restored prompt is resent under its id; its saved bubble is already in the transcript.
        if (prompt.clientId != null && messages.any { it.clientId == prompt.clientId }) return messages
        val last = messages.lastOrNull()
        val closed =
            if (steered && last?.role == ChatMessage.Role.ASSISTANT && last.isStreaming) {
                messages.dropLast(1) + last.copy(isStreaming = false)
            } else {
                messages
            }
        return closed +
            ChatMessage(
                role = ChatMessage.Role.USER,
                contentBlocks = prompt.blocks,
                createdAt = System.currentTimeMillis(),
                clientId = prompt.clientId,
            )
    }

    private fun appendText(
        messages: List<ChatMessage>,
        toolCallIndex: Map<String, ToolCallLocation>,
        chunk: TextChunk,
        timestampMs: Long?,
        nowMs: Long?,
    ): ReducerResult {
        if (chunk.block is ContentBlock.Text && chunk.block.text.isEmpty()) {
            return ReducerResult(messages, toolCallIndex)
        }
        val mutableMessages = messages.mutableCopy()
        val targetIndex = mutableMessages.textTargetIndex(chunk, timestampMs)

        val message = mutableMessages[targetIndex]

        // One segment per chunk. Folding the chunk into the trailing segment's text would copy
        // the whole accumulated bubble on every chunk — O(n^2) bytes across a replay, which is
        // what made long transcripts slow to load. So chunks land as their own segments and
        // [finishStreaming] folds adjacent MESSAGE segments into one per turn, which is also where
        // the flat `content` view is derived. Markdown is parsed per segment, not per message, so
        // until that fold a live reply renders as one document per chunk and a construct split
        // across a chunk boundary shows as literal text — the fold is what makes the settled
        // reply a single document again.
        val newSegments: PersistentList<AssistantSegment> =
            message.segments.mutate { segments ->
                segments.add(
                    AssistantSegment(
                        id = UUID.randomUUID().toString(),
                        kind = chunk.kind,
                        contentBlock = chunk.block,
                        cachedBlob = chunk.cachedBlob,
                        receivedAtMs = nowMs,
                    ),
                )
            }

        mutableMessages[targetIndex] =
            message.copy(
                segments = newSegments,
                isStreaming = true,
                messageId = message.messageId ?: chunk.messageId,
            )
        return ReducerResult(mutableMessages.build(), toolCallIndex)
    }

    /**
     * Reuses the trailing assistant bubble when the chunk continues it, otherwise seeds a fresh
     * one: the first chunk of a turn, or one carrying a different ACP message id. A chunk with no
     * id always continues the bubble, so agents that don't send ids keep the old grouping.
     */
    private fun MutableList<ChatMessage>.textTargetIndex(
        chunk: TextChunk,
        timestampMs: Long?,
    ): Int {
        val lastMessage = lastOrNull()
        val continuesBubble =
            lastMessage?.role == ChatMessage.Role.ASSISTANT &&
                (
                    chunk.messageId == null ||
                        lastMessage.messageId == null ||
                        lastMessage.messageId == chunk.messageId
                )
        if (continuesBubble) return lastIndex
        // A new id means the previous message is complete: close it, as a steer does, or it reads
        // as still streaming (its tool group never folds) until the whole turn ends.
        if (lastMessage?.role == ChatMessage.Role.ASSISTANT && lastMessage.isStreaming) {
            this[lastIndex] = lastMessage.closedByTurnClose()
        }
        add(
            ChatMessage(
                role = ChatMessage.Role.ASSISTANT,
                isStreaming = true,
                createdAt = timestampMs ?: System.currentTimeMillis(),
                messageId = chunk.messageId,
            ),
        )
        return lastIndex
    }

    private fun updatePlan(
        messages: List<ChatMessage>,
        entries: List<PlanEntry>,
        timestampMs: Long?,
        nowMs: Long?,
    ): List<ChatMessage> {
        if (entries.isEmpty()) return messages
        val mutableMessages = messages.mutableCopy()

        val lastMessage = mutableMessages.lastOrNull()
        val targetIndex =
            if (lastMessage?.role == ChatMessage.Role.ASSISTANT) {
                mutableMessages.lastIndex
            } else {
                val newMessage =
                    ChatMessage(
                        role = ChatMessage.Role.ASSISTANT,
                        isStreaming = true,
                        createdAt = timestampMs ?: System.currentTimeMillis(),
                    )
                mutableMessages.add(newMessage)
                mutableMessages.lastIndex
            }

        val message = mutableMessages[targetIndex]

        // Plans are a log: each update replaces the preceding plan segment rather than stacking
        val newSegments: PersistentList<AssistantSegment> =
            message.segments.mutate { segments ->
                val existingPlanIndex = segments.indexOfLast { it.kind == AssistantSegment.Kind.PLAN }
                if (existingPlanIndex != -1) {
                    segments[existingPlanIndex] =
                        segments[existingPlanIndex].copy(
                            planEntries = entries,
                        )
                } else {
                    segments.add(
                        AssistantSegment(
                            id = UUID.randomUUID().toString(),
                            kind = AssistantSegment.Kind.PLAN,
                            planEntries = entries,
                            receivedAtMs = nowMs,
                        ),
                    )
                }
            }

        mutableMessages[targetIndex] =
            message.copy(
                segments = newSegments,
                isStreaming = true,
            )
        return mutableMessages.build()
    }

    private fun upsertToolCall(
        messages: List<ChatMessage>,
        toolCallIndex: Map<String, ToolCallLocation>,
        event: AppSessionEvent.ToolCallStarted,
        nowMs: Long? = null,
    ): ReducerResult {
        val toolCallId = event.toolCallId.ifBlank { "tool_${UUID.randomUUID()}" }

        // Idempotent: a ToolCallStarted with an id already known to the index (replay,
        // out-of-order bootstrap from updateToolCall) must not duplicate the segment. Some
        // agents restart their ids every turn, so an id from an earlier message is a new call;
        // treating it as a replay would rewrite that older turn's call.
        val existing = toolCallIndex[toolCallId]?.let { locateToolCall(messages, toolCallIndex, toolCallId)?.first }
        if (existing != null && existing.messageIndex == messages.lastIndex) {
            return ReducerResult(messages, toolCallIndex)
        }

        val mutableMessages = messages.mutableCopy()
        val lastMessage = mutableMessages.lastOrNull()
        val targetIndex =
            if (lastMessage?.role == ChatMessage.Role.ASSISTANT && lastMessage.isStreaming) {
                // Attach to the actively streaming bubble rather than creating a new message
                mutableMessages.lastIndex
            } else {
                mutableMessages.add(
                    ChatMessage(
                        role = ChatMessage.Role.ASSISTANT,
                        isStreaming = true,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
                mutableMessages.lastIndex
            }

        val message = mutableMessages[targetIndex]
        val newSegmentIndex = message.segments.size

        val newSegment =
            AssistantSegment(
                id = UUID.randomUUID().toString(),
                kind = AssistantSegment.Kind.TOOL_CALL,
                toolCall =
                    ToolCallDisplay(
                        toolCallId = toolCallId,
                        title = event.title.ifBlank { "Tool Call" },
                        kind = event.kind,
                        status = event.status,
                        content = event.content,
                        rawInput = event.rawInput,
                        locations = event.locations,
                    ),
                receivedAtMs = nowMs,
            )
        val newSegments = message.segments.adding(newSegment)
        mutableMessages[targetIndex] = message.copy(segments = newSegments)
        val location = ToolCallLocation(targetIndex, newSegmentIndex)
        val newIndex = toolCallIndex.toPersistentMap().putting(toolCallId, location)
        return ReducerResult(mutableMessages.build(), newIndex)
    }

    private fun updateToolCall(
        messages: List<ChatMessage>,
        toolCallIndex: Map<String, ToolCallLocation>,
        event: AppSessionEvent.ToolCallUpdated,
        nowMs: Long?,
    ): ReducerResult {
        val incomingToolCallId = event.toolCallId.ifBlank { "tool_${UUID.randomUUID()}" }
        val located = locateToolCall(messages, toolCallIndex, incomingToolCallId)
        if (located == null) {
            // Out-of-order event: ToolCallUpdated arrived before ToolCallStarted. Bootstrap a
            // ToolCallStarted entry first and then apply the update on top. The bootstrap
            // populates the index, so the recursive call resolves in O(1).
            val bootstrapped =
                upsertToolCall(
                    messages,
                    toolCallIndex,
                    AppSessionEvent.ToolCallStarted(
                        toolCallId = incomingToolCallId,
                        title = event.title ?: "Tool Call",
                        kind = event.kind,
                        status = event.status,
                        rawInput = event.rawInput,
                        locations = event.locations,
                    ),
                    nowMs,
                )
            return updateToolCall(
                bootstrapped.messages,
                bootstrapped.toolCallIndex,
                event.copy(toolCallId = incomingToolCallId),
                nowMs,
            )
        }

        val (location, resolvedIndex) = located
        val messageIndex = location.messageIndex
        val segmentIndex = location.segmentIndex
        val mutableMessages = messages.mutableCopy()
        val message = mutableMessages[messageIndex]

        val newSegments: PersistentList<AssistantSegment> =
            message.segments.mutate { segments ->
                segments[segmentIndex] = applyToolCallUpdate(segments[segmentIndex], event)
            }
        mutableMessages[messageIndex] = message.copy(segments = newSegments)
        return ReducerResult(mutableMessages.build(), resolvedIndex)
    }

    /** Folds a tool-call update into the segment that carries the call; absent fields keep their value. */
    private fun applyToolCallUpdate(
        oldSegment: AssistantSegment,
        event: AppSessionEvent.ToolCallUpdated,
    ): AssistantSegment {
        val oldToolCall = oldSegment.toolCall
        return oldSegment.copy(
            toolCall =
                oldToolCall?.copy(
                    content = mergedContent(oldToolCall.content, event.content),
                    status = event.status ?: oldToolCall.status,
                    title = event.title ?: oldToolCall.title.ifBlank { "Tool Call" },
                    kind = event.kind ?: oldToolCall.kind,
                    rawInput = event.rawInput ?: oldToolCall.rawInput,
                    rawOutput = event.rawOutput ?: oldToolCall.rawOutput,
                    locations = event.locations ?: oldToolCall.locations,
                ),
        )
    }

    private fun updateToolCallPermission(
        messages: List<ChatMessage>,
        toolCallIndex: Map<String, ToolCallLocation>,
        event: AppSessionEvent.ToolPermissionRequested,
    ): ReducerResult {
        // Ensure the tool call exists. Permission requests can arrive before the
        // corresponding ToolCallStarted (e.g. when a permission UI is shown immediately).
        val bootstrapped =
            if (toolCallIndex.containsKey(event.toolCallId)) {
                ReducerResult(messages, toolCallIndex)
            } else {
                upsertToolCall(
                    messages,
                    toolCallIndex,
                    AppSessionEvent.ToolCallStarted(
                        toolCallId = event.toolCallId,
                        title = event.title ?: "Permission Request",
                        kind = ToolKind.OTHER,
                        status = ToolCallStatus.PENDING,
                    ),
                )
            }

        val located =
            locateToolCall(bootstrapped.messages, bootstrapped.toolCallIndex, event.toolCallId)
                ?: return bootstrapped
        val (location, resolvedIndex) = located
        val mutableMessages = bootstrapped.messages.mutableCopy()
        val message = mutableMessages[location.messageIndex]
        val oldSegment = message.segments[location.segmentIndex]
        val oldToolCall = oldSegment.toolCall ?: return bootstrapped

        val newSegments: PersistentList<AssistantSegment> =
            message.segments.mutate { segments ->
                segments[location.segmentIndex] =
                    oldSegment.copy(
                        toolCall =
                            oldToolCall.copy(
                                title = oldToolCall.title.ifBlank { event.title ?: "Permission Request" },
                                status = ToolCallStatus.PENDING,
                                permissionRequestId = event.requestId,
                                permissionOptions =
                                    event.options.map {
                                        AcpPermissionOption(
                                            id = it.id,
                                            label = it.label,
                                            kind = it.kind ?: "unknown",
                                        )
                                    },
                            ),
                    )
            }
        mutableMessages[location.messageIndex] = message.copy(segments = newSegments)
        return ReducerResult(mutableMessages.build(), resolvedIndex)
    }

    private fun clearToolCallPermission(
        messages: List<ChatMessage>,
        toolCallIndex: Map<String, ToolCallLocation>,
        toolCallId: String,
    ): ReducerResult {
        val located =
            locateToolCall(messages, toolCallIndex, toolCallId)
                ?: return ReducerResult(messages, toolCallIndex)
        val (location, resolvedIndex) = located
        val mutableMessages = messages.mutableCopy()
        val message = mutableMessages[location.messageIndex]
        val oldSegment = message.segments[location.segmentIndex]
        val oldToolCall = oldSegment.toolCall ?: return ReducerResult(messages, resolvedIndex)

        val newSegments: PersistentList<AssistantSegment> =
            message.segments.mutate { segments ->
                segments[location.segmentIndex] =
                    oldSegment.copy(
                        toolCall =
                            oldToolCall.copy(
                                permissionOptions = null,
                                permissionRequestId = null,
                                // A PENDING tool call that had a permission request transitions to
                                // IN_PROGRESS once permission is granted (or denied)
                                status =
                                    if (oldToolCall.status == ToolCallStatus.PENDING &&
                                        oldToolCall.permissionRequestId != null
                                    ) {
                                        ToolCallStatus.IN_PROGRESS
                                    } else {
                                        oldToolCall.status
                                    },
                            ),
                    )
            }
        mutableMessages[location.messageIndex] = message.copy(segments = newSegments)
        return ReducerResult(mutableMessages.build(), resolvedIndex)
    }

    /**
     * Resolves where [toolCallId] lives right now, repairing the index when it points at some
     * other segment. The index is a cache, not a fixed address: [finishStreaming] folds adjacent
     * MESSAGE segments into one when a turn closes, which moves every tool call that follows them
     * down, and the index is not rebuilt on the runtime-owned close paths. Without the re-check a
     * late update would write to whatever segment now sits at the recorded index (or throw).
     *
     * Returns the location plus the (possibly repaired) index, or null when the id is nowhere to
     * be found — the caller's bootstrap path.
     */
    private fun locateToolCall(
        messages: List<ChatMessage>,
        toolCallIndex: Map<String, ToolCallLocation>,
        toolCallId: String,
    ): Pair<ToolCallLocation, Map<String, ToolCallLocation>>? {
        val indexed = toolCallIndex[toolCallId]
        if (indexed != null && toolCallIdAt(messages, indexed) == toolCallId) {
            return indexed to toolCallIndex
        }
        messages.forEachIndexed { messageIndex, message ->
            message.segments.forEachIndexed { segmentIndex, segment ->
                if (segment.toolCall?.toolCallId == toolCallId) {
                    val location = ToolCallLocation(messageIndex, segmentIndex)
                    return location to toolCallIndex.toPersistentMap().putting(toolCallId, location)
                }
            }
        }
        return null
    }

    /** The tool call id recorded at [location], or null when the location points at nothing. */
    private fun toolCallIdAt(
        messages: List<ChatMessage>,
        location: ToolCallLocation,
    ): String? =
        messages
            .getOrNull(location.messageIndex)
            ?.segments
            ?.getOrNull(location.segmentIndex)
            ?.toolCall
            ?.toolCallId

    /**
     * Clears the streaming flag on every message that carries it.
     *
     * TurnComplete can arrive for a streaming message in any position, and more than one bubble can
     * be streaming at once (the order of prompt events is not guaranteed to be sequential). The
     * runtime derives its streaming flag as an OR over all messages ([reduce]), and
     * the chat UI's STOP action is driven by that flag, so every streaming bubble must be cleared -
     * a single orphan left behind keeps the snapshot streaming forever and strands the user on STOP.
     *
     * Also settles what the bubble renders (see [closedByTurnClose]): chunks arrive as one segment
     * each ([appendText]), so this is where adjacent MESSAGE (and THOUGHT) segments fold back into a single
     * markdown document and where the flat `content` view is derived. Both run once per turn,
     * which is the point - doing either per chunk is the O(n^2) copy that the segment-per-chunk
     * shape exists to avoid. [reduce] routes TurnEndUnheard through this method
     * too, which is what gives a hydrated transcript its content and its single-segment replies.
     */

    fun finishStreaming(messages: List<ChatMessage>): List<ChatMessage> {
        if (messages.none { it.needsTurnCloseRewrite() }) return messages
        return messages.map { message ->
            if (message.needsTurnCloseRewrite()) message.closedByTurnClose() else message
        }
    }
}

/** Closes [end]'s turn. A dropped stream says nothing of its calls, so the next attach settles those. */
private fun closeTurn(
    messages: List<ChatMessage>,
    end: AppSessionEvent.TurnComplete,
): List<ChatMessage> {
    val closed = SessionMessageReducer.finishStreaming(messages)
    return if (end.endsUnheard()) closed else failUnfinishedToolCalls(closed)
}

/**
 * Marks all PENDING / IN_PROGRESS tool calls FAILED once no turn remains active. A turn cut
 * short (stopped, stream failed, agent crashed) may never send another update, so left alone
 * they would spin forever. Steering inserts user messages within a turn, so the last user
 * message cannot bound this cleanup. A late status update still overrides this fallback.
 */
internal fun failUnfinishedToolCalls(messages: List<ChatMessage>): List<ChatMessage> {
    if (messages.none { it.segments.any(AssistantSegment::isUnfinishedCall) }) {
        return messages
    }
    return messages.map { message ->
        if (message.segments.none(AssistantSegment::isUnfinishedCall)) {
            message
        } else {
            message.copy(
                segments =
                    message.segments
                        .map { segment ->
                            if (segment.isUnfinishedCall()) {
                                segment.copy(toolCall = segment.toolCall?.copy(status = ToolCallStatus.FAILED))
                            } else {
                                segment
                            }
                        }.toPersistentList(),
            )
        }
    }
}

private fun AssistantSegment.isUnfinishedCall(): Boolean =
    toolCall?.status == ToolCallStatus.PENDING || toolCall?.status == ToolCallStatus.IN_PROGRESS

/**
 * An update's content replaces the call's, except that diffs already reported survive an update
 * that brings none: agents send the diff when the edit is proposed, then finish it with only text.
 */
private fun mergedContent(
    old: List<ToolCallContent>?,
    new: List<ToolCallContent>?,
): List<ToolCallContent>? {
    if (new == null) return old
    val keptDiffs = old.orEmpty().filterIsInstance<ToolCallContent.Diff>()
    return if (keptDiffs.isEmpty() || new.any { it is ToolCallContent.Diff }) new else keptDiffs + new
}
