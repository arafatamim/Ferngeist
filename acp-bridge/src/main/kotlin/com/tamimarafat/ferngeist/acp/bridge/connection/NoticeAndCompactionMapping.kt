package com.tamimarafat.ferngeist.acp.bridge.connection

import com.agentclientprotocol.model.SessionUpdate
import com.tamimarafat.ferngeist.acp.bridge.connection.transport.InBandReplayNotices
import com.tamimarafat.ferngeist.acp.bridge.connection.transport.LOAD_RESET_METHOD
import com.tamimarafat.ferngeist.acp.bridge.connection.transport.RESUMED_METHOD
import com.tamimarafat.ferngeist.acp.bridge.session.AppSessionEvent
import com.tamimarafat.ferngeist.core.model.ChatNotice
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** Notice, compaction and replay-notice updates; any other update left to this one is unknown. */
internal fun mapOtherUpdate(update: SessionUpdate): AppSessionEvent =
    when (update) {
        is SessionUpdate.Notice -> {
            AppSessionEvent.Notice(
                ChatNotice(
                    severity = update.notice.severity.value,
                    title = update.notice.title,
                    description = update.notice.description,
                ),
            )
        }

        is SessionUpdate.CompactionUpdate -> {
            AppSessionEvent.CompactionUpdated(
                compactionId = update.update.compactionId,
                status = update.update.status.value,
                summary = update.update.summary,
                error = update.update.error,
            )
        }

        is SessionUpdate.CompactionSummaryChunk -> {
            AppSessionEvent.CompactionSummaryAppended(
                compactionId = update.chunk.compactionId,
                content = normalizeContent(update.chunk.content),
            )
        }

        else -> {
            (update as? SessionUpdate.UnknownSessionUpdate)?.let(::mapReplayNotice)
                ?: AppSessionEvent.Unknown(update.toString())
        }
    }

/** A gateway notice [InBandReplayNotices] put among the updates; null for a kind that is none. */
private fun mapReplayNotice(update: SessionUpdate.UnknownSessionUpdate): AppSessionEvent? {
    val discardsEarlier =
        when (update.sessionUpdateType) {
            LOAD_RESET_METHOD -> true
            RESUMED_METHOD -> false
            else -> return null
        }
    val updates = (update.rawJson["updates"] as? JsonPrimitive)?.intOrNull
    return AppSessionEvent.ReplayTotal(updates, discardsEarlier)
}
