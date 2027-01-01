package com.tamimarafat.ferngeist.acp.bridge.connection

import com.agentclientprotocol.model.SessionUpdate
import com.tamimarafat.ferngeist.acp.bridge.connection.transport.LOAD_RESET_METHOD
import com.tamimarafat.ferngeist.acp.bridge.session.AppSessionEvent
import com.tamimarafat.ferngeist.core.model.ChatNotice

/** Notice, compaction and load-reset updates; any other update left to this one is unknown. */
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
            val kind = (update as? SessionUpdate.UnknownSessionUpdate)?.sessionUpdateType
            if (kind == LOAD_RESET_METHOD) AppSessionEvent.LoadReset else AppSessionEvent.Unknown(update.toString())
        }
    }
