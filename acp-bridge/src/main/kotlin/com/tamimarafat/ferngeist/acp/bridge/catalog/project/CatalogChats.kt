package com.tamimarafat.ferngeist.acp.bridge.catalog.project

import com.tamimarafat.ferngeist.acp.bridge.catalog.turns.CatalogTurnActivity
import com.tamimarafat.ferngeist.acp.bridge.catalog.turns.activeTurnStatuses
import com.tamimarafat.ferngeist.core.model.LaunchableTarget
import com.tamimarafat.ferngeist.core.model.SessionSummary
import com.tamimarafat.ferngeist.core.model.TurnActivity
import com.tamimarafat.ferngeist.core.model.TurnStatus
import com.tamimarafat.ferngeist.core.model.chatIdFor
import com.tamimarafat.ferngeist.core.model.isInside

/**
 * [target]'s chats: its gateway snapshot's part when the snapshot has one, else its [stored]
 * listing, plus [created] chats neither lists yet. Newest first.
 */
internal fun chatsOf(
    target: LaunchableTarget?,
    snapshots: Map<String, ProjectSnapshot>,
    stored: List<SessionSummary>,
    created: List<SessionSummary>,
): List<SessionSummary> {
    val listed = target?.let { snapshotChats(it, snapshots) } ?: stored
    val listedIds = listed.map { it.id }.toSet()
    return visibleChats(target, snapshots, listed + created.filter { it.id !in listedIds })
        .sortedByDescending { it.updatedAt ?: 0L }
}

/** [target]'s part of its gateway snapshot, or null when it is direct or the snapshot lacks it. */
internal fun snapshotChats(
    target: LaunchableTarget,
    snapshots: Map<String, ProjectSnapshot>,
): List<SessionSummary>? {
    val fallback = snapshots["agent-${target.id}"]?.listings?.get(target.id)
    if (target !is LaunchableTarget.GatewayAgent) return fallback
    val snapshot = snapshots[target.gatewaySource.id]
    val hidden = snapshot?.suppressed?.get(target.binding.agentId).orEmpty()
    val chats =
        fallback ?: snapshot?.agents?.get(target.binding.agentId)?.map { it.toProjectChat(target).second.summary }
    return chats?.filterNot { it.id in hidden }?.let { visibleChats(target, snapshots, it) }
}

/**
 * The newest [limit] chats across [targets]: snapshot parts where they exist, [stored] rows for
 * every other target, plus [created] chats (by target id) not listed yet.
 */
internal fun recentChatsOf(
    targets: List<LaunchableTarget>,
    snapshots: Map<String, ProjectSnapshot>,
    stored: List<SessionSummary>,
    created: Map<String, List<SessionSummary>>,
    limit: Int,
): List<SessionSummary> =
    catalogChatsOf(targets, snapshots, stored, created)
        .sortedByDescending { it.updatedAt ?: 0L }
        .take(limit)

internal fun catalogChatsOf(
    targets: List<LaunchableTarget>,
    snapshots: Map<String, ProjectSnapshot>,
    stored: List<SessionSummary>,
    created: Map<String, List<SessionSummary>>,
): List<SessionSummary> {
    val fromSnapshots =
        targets
            .mapNotNull { target ->
                snapshotChats(target, snapshots)?.let { target.id to it }
            }.toMap()
    val storedRows =
        stored
            .filter { row ->
                row.serverId !in fromSnapshots && targets.any { it.id == row.serverId }
            }.groupBy { it.serverId }
    val serverIds = fromSnapshots.keys + storedRows.keys + created.keys
    return serverIds
        .flatMap { serverId ->
            val listed = fromSnapshots[serverId] ?: storedRows[serverId].orEmpty()
            val listedIds = listed.map { it.id }.toSet()
            visibleChats(
                targets.firstOrNull { it.id == serverId },
                snapshots,
                listed +
                    created[serverId].orEmpty().filter { it.id !in listedIds }.map {
                        it.copy(
                            serverId = serverId,
                        )
                    },
            )
        }
}

private const val HOME_SESSION_LIMIT = 5

internal fun homeChatsOf(
    targets: List<LaunchableTarget>,
    snapshots: Map<String, ProjectSnapshot>,
    listed: List<SessionSummary>,
    turns: CatalogTurnActivity,
    projects: List<ProjectSummary>,
): List<HomeChat> {
    val targetById = targets.associateBy { it.id }
    val listedById = listed.associateBy { chatIdFor(it.serverId, it.id) }
    val provisional = provisionalChatsOf(targetById, snapshots, listedById.keys, turns)
    val chats = listedById + provisional
    return chats.entries
        .sortedWith(
            compareByDescending<Map.Entry<String, SessionSummary>> {
                turns.statuses[it.key]?.status in activeTurnStatuses
            }.thenByDescending { recency(it.value, turns.completedAt[it.key]) ?: 0L },
        ).asSequence()
        .mapNotNull { (key, summary) ->
            val target = targetById[summary.serverId] ?: return@mapNotNull null
            val worktree =
                projects.firstNotNullOfOrNull { project ->
                    project.chats
                        .firstOrNull {
                            it.target.id == summary.serverId &&
                                it.summary.id == summary.id &&
                                it.worktree != null
                        }?.worktree
                        ?.let { project.repo to it }
                }
            HomeChat(
                summary = summary.copy(updatedAt = recency(summary, turns.completedAt[key])),
                target = target,
                activity = turns.statuses[key] ?: TurnActivity(),
                projectPath = worktree?.first,
                worktreePath = worktree?.second,
                canResume = key in listedById,
            )
        }.take(HOME_SESSION_LIMIT)
        .toList()
}

private val completedTurnStatuses = setOf(TurnStatus.FINISHED, TurnStatus.ERROR)

private fun provisionalChatsOf(
    targets: Map<String, LaunchableTarget>,
    snapshots: Map<String, ProjectSnapshot>,
    listed: Set<String>,
    turns: CatalogTurnActivity,
): Map<String, SessionSummary> =
    turns.statuses
        .filter { (key, activity) ->
            val recentOutcome = key in turns.completedAt && activity.status in completedTurnStatuses
            key !in listed && (activity.status in activeTurnStatuses || recentOutcome)
        }.keys
        .mapNotNull { key ->
            val serverId = key.substringBefore('/')
            val target = targets[serverId] ?: return@mapNotNull null
            // A turn without a cwd cannot clear a known missing-checkout filter.
            val snapshot = (target as? LaunchableTarget.GatewayAgent)?.let { snapshots[it.gatewaySource.id] }
            if (!snapshot?.missingPaths.isNullOrEmpty()) return@mapNotNull null
            val summary = SessionSummary(id = key.substringAfter('/'), serverId = serverId)
            visibleChats(target, snapshots, listOf(summary)).singleOrNull()?.let { key to it }
        }.toMap()

private fun recency(
    summary: SessionSummary,
    completedAt: Long?,
): Long? = completedAt?.coerceAtLeast(summary.updatedAt ?: Long.MIN_VALUE) ?: summary.updatedAt

/** Confirmed filesystem removals remain authoritative across stale per-agent listings. */
internal fun visibleChats(
    target: LaunchableTarget?,
    snapshots: Map<String, ProjectSnapshot>,
    chats: List<SessionSummary>,
): List<SessionSummary> {
    if (target !is LaunchableTarget.GatewayAgent) return chats
    val snapshot = snapshots[target.gatewaySource.id] ?: return chats
    val paths = snapshot.missingPaths.values.flatten()
    val hidden = snapshot.suppressed[target.binding.agentId].orEmpty()
    return chats.filterNot { chat ->
        chat.id in hidden || chat.cwd?.let { cwd -> paths.any { isInside(cwd, it) } } == true
    }
}
