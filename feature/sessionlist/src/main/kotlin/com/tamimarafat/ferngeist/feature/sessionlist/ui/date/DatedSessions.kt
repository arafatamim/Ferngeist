package com.tamimarafat.ferngeist.feature.sessionlist.ui.date

import com.tamimarafat.ferngeist.core.model.SessionSummary
import com.tamimarafat.ferngeist.core.model.TurnStatus
import com.tamimarafat.ferngeist.core.model.sessionActivityOrder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Calendar buckets retain server/session identity, with unknown activity last. A chat mid-turn counts
 * as [today] and leads its bucket, including when its turn started on an earlier day.
 */
internal fun datedSessions(
    sessions: List<SessionSummary>,
    zone: ZoneId,
    today: LocalDate,
    isLive: (SessionSummary) -> Boolean,
): Map<LocalDate?, List<SessionSummary>> =
    sessions
        .sortedWith(
            sessionActivityOrder(
                { if (isLive(it)) TurnStatus.WORKING else TurnStatus.UNKNOWN },
                { it.updatedAt },
                { it.serverId },
                { it.id },
            ),
        ).groupBy {
            if (isLive(it)) today else it.updatedAt?.let { ms -> Instant.ofEpochMilli(ms).atZone(zone).toLocalDate() }
        }
