package com.tamimarafat.ferngeist.acp.bridge.session

import com.agentclientprotocol.model.ContentBlock
import com.agentclientprotocol.model.MaybeUndefined
import com.tamimarafat.ferngeist.core.model.ChatCompaction
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.ChatNotice
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.toPersistentList

/** The transcript after [event] added or patched a seam; unchanged for any other event. */
internal fun List<ChatMessage>.applyingSeam(event: AppSessionEvent): List<ChatMessage> =
    when (event) {
        is AppSessionEvent.CompactionUpdated -> patchingCompaction(event)
        is AppSessionEvent.CompactionSummaryAppended -> appendingSummary(event)
        is AppSessionEvent.Notice -> addingNotice(event.notice)
        else -> this
    }

private fun List<ChatMessage>.addingNotice(notice: ChatNotice): List<ChatMessage> =
    toPersistentList().addingSeam(
        ChatMessage(id = "notice-${notice.id}", role = ChatMessage.Role.SYSTEM, notice = notice),
    )

private fun List<ChatMessage>.patchingCompaction(event: AppSessionEvent.CompactionUpdated): List<ChatMessage> =
    upsertingCompaction(event.compactionId) {
        it.copy(
            status = event.status,
            summary = event.summary.appliedTo(it.summary).orEmpty(),
            error = event.error.appliedTo(it.error),
        )
    }

private fun List<ChatMessage>.appendingSummary(event: AppSessionEvent.CompactionSummaryAppended): List<ChatMessage> =
    upsertingCompaction(event.compactionId) { it.copy(summary = it.summary.appending(event.content)) }

private fun <T> MaybeUndefined<T>.appliedTo(current: T?): T? =
    when (this) {
        MaybeUndefined.Undefined -> current
        MaybeUndefined.Null -> null
        is MaybeUndefined.Value -> value
    }

/** Chunks of one text run are stored as one block; other metadata starts a new one. */
private fun List<ContentBlock>.appending(block: ContentBlock): List<ContentBlock> {
    val last = lastOrNull() as? ContentBlock.Text
    val continues = last != null && block is ContentBlock.Text && last.copy(text = block.text) == block
    return if (continues) dropLast(1) + block.copy(text = last.text + block.text) else this + block
}

/** Patches [compactionId]'s entry where it stands, or adds one where it first arrived. */
private fun List<ChatMessage>.upsertingCompaction(
    compactionId: String,
    patch: (ChatCompaction) -> ChatCompaction,
): List<ChatMessage> {
    val messages = toPersistentList()
    val index = indexOfLast { it.compaction?.id == compactionId }
    if (index >= 0) {
        val entry = this[index]
        return messages.replacingAt(index, entry.copy(compaction = entry.compaction?.let(patch)))
    }
    return messages.addingSeam(
        ChatMessage(
            id = "compaction-$compactionId",
            role = ChatMessage.Role.SYSTEM,
            compaction = patch(ChatCompaction(compactionId)),
        ),
    )
}

/**
 * Adds a seam above an optimistic reply that has nothing yet, otherwise below the reply so far,
 * which closes so that what follows streams under the seam.
 */
private fun PersistentList<ChatMessage>.addingSeam(entry: ChatMessage): PersistentList<ChatMessage> {
    val reply = lastOrNull()?.takeIf { it.role == ChatMessage.Role.ASSISTANT && it.isStreaming }
    return when {
        reply == null -> adding(entry)
        reply.segments.isEmpty() -> addingAt(lastIndex, entry)
        else -> replacingAt(lastIndex, reply.closedByTurnClose()).adding(entry)
    }
}
