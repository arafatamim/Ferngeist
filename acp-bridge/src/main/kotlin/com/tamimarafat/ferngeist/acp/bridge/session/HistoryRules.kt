package com.tamimarafat.ferngeist.acp.bridge.session

import com.tamimarafat.ferngeist.acp.bridge.session.blob.cacheReplyBlob
import com.tamimarafat.ferngeist.core.model.AssistantSegment
import com.tamimarafat.ferngeist.core.model.ChatMessage
import kotlinx.collections.immutable.toPersistentList

/*
 * How the parts of a transcript loaded from its newest turns fit together.
 */

/** Gives up on a replay into an attached session: the transcript it was replacing stays. */
internal suspend fun SessionRuntime.abandonHydration() = publishChange { live, _ -> live }

/**
 * Puts [events], the turns before [cursor], above the transcript; [next] pages further back. Dropped
 * when a load replaced the transcript meanwhile.
 */
internal suspend fun SessionRuntime.prependHistory(
    cursor: HistoryCursor,
    events: List<AppSessionEvent>,
    next: HistoryCursor?,
) {
    // Reduced apart from the live state, so a page cannot overwrite the current title, mode or commands.
    val page =
        events.fold(RuntimeData()) { data, event ->
            reduce(data, event.cacheReplyBlob(blobCache, ioDispatcher), nowMs = null, eventSeq = 0)
        }
    publishChange { live, loadState ->
        live
            .takeIf { it.older == cursor && loadState == SessionLoadState.READY }
            ?.prepending(page)
            ?.copy(older = next)
    }
}

/**
 * A tail load sends the latest earlier plan ahead of the newest turns as session state. A plan lives
 * in the transcript, and this one arrives in its place with the older turns.
 */
internal fun RuntimeData.withoutStatePlan(): RuntimeData {
    val count =
        messages.indexOfFirst { message ->
            message.role != ChatMessage.Role.ASSISTANT ||
                message.segments.any { it.kind != AssistantSegment.Kind.PLAN }
        }
    if (count <= 0) return this
    return copy(messages = messages.drop(count), toolCallIndex = toolCallIndex.shiftedBy(-count))
}

/**
 * This transcript under [page], the older turns reduced on their own. The state stays this one's:
 * only the page's messages are taken. Nothing in it is still running, so an unfinished call failed.
 */
private fun RuntimeData.prepending(page: RuntimeData): RuntimeData {
    var head = failUnfinishedToolCalls(SessionMessageReducer.finishStreaming(page.messages))
    var tail = messages
    // A page can be cut inside a user message of several blocks, which leaves a half on each side.
    val half = head.lastOrNull()
    val rest = tail.firstOrNull()
    if (half != null && rest != null && half.isFirstHalfOf(rest)) {
        head = head.dropLast(1)
        tail = listOf(rest.copy(contentBlocks = half.contentBlocks + rest.contentBlocks)) + tail.drop(1)
    }
    val joined = (head + tail).toPersistentList()
    return copy(
        messages = joined,
        toolCallIndex = page.toolCallIndex + toolCallIndex.shiftedBy(joined.size - messages.size),
    )
}

private fun ChatMessage.isFirstHalfOf(next: ChatMessage): Boolean =
    role == ChatMessage.Role.USER &&
        next.role == ChatMessage.Role.USER &&
        clientId == next.clientId &&
        (messageId == null || next.messageId == null || messageId == next.messageId)

private fun Map<String, ToolCallLocation>.shiftedBy(messages: Int): Map<String, ToolCallLocation> =
    mapValues { (_, location) -> location.copy(messageIndex = location.messageIndex + messages) }
