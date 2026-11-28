package com.tamimarafat.ferngeist.acp.bridge.catalog.project

import com.tamimarafat.ferngeist.acp.bridge.catalog.turns.CatalogTurnActivity
import com.tamimarafat.ferngeist.acp.bridge.catalog.turns.activeTurnStatuses
import com.tamimarafat.ferngeist.core.model.GatewaySource
import com.tamimarafat.ferngeist.core.model.LaunchableTarget
import com.tamimarafat.ferngeist.core.model.SessionActivityRow
import com.tamimarafat.ferngeist.core.model.SessionSummary
import com.tamimarafat.ferngeist.core.model.TurnActivity
import com.tamimarafat.ferngeist.core.model.TurnStatus
import com.tamimarafat.ferngeist.core.model.chatIdFor
import com.tamimarafat.ferngeist.core.model.isInside
import com.tamimarafat.ferngeist.core.model.sessionActivityOrder
import com.tamimarafat.ferngeist.gateway.projects.GatewayProjectLine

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

internal class SessionRecency {
    private var times = emptyMap<String, Long>()

    fun update(
        rows: List<SessionActivityRow>,
        turns: CatalogTurnActivity,
        now: Long,
    ): List<SessionActivityRow> {
        val retained = mutableMapOf<String, Long>()
        val byChat =
            rows.groupBy { row ->
                val target = row.target as? LaunchableTarget.GatewayAgent
                target?.let { gatewayChatKey(it, row.summary.id) } ?: Triple("", row.target.id, row.summary.id)
            }
        val updated =
            byChat.values.flatMap { aliases ->
                val keys = aliases.map { chatIdFor(it.target.id, it.summary.id) }
                val observed = keys.flatMap { listOfNotNull(turns.startedAt[it], turns.completedAt[it]) }
                val current = (observed + aliases.mapNotNull { it.summary.updatedAt }).maxOrNull()?.coerceAtMost(now)
                val time = (listOfNotNull(current) + keys.mapNotNull(times::get)).maxOrNull()
                val activity =
                    aliases
                        .maxWith(
                            compareBy<SessionActivityRow> {
                                it.activity.status in activeTurnStatuses
                            }.thenBy { it.activity.status },
                        ).activity
                aliases.zip(keys) { row, key ->
                    if (time != null) retained[key] = time
                    row.copy(summary = row.summary.copy(updatedAt = time), activity = activity)
                }
            }
        times = retained
        return updated
    }
}

internal val sessionRowOrder =
    sessionActivityOrder<SessionActivityRow>(
        { it.activity.status },
        { it.summary.updatedAt },
        { it.target.id },
        { it.summary.id },
    )

internal data class CatalogListings(
    val targets: Map<String, LaunchableTarget>,
    val snapshots: Map<String, ProjectSnapshot>,
    val projects: List<ProjectSummary>,
    val listed: List<SessionActivityRow>,
    val agentStatuses: Map<String, GatewayProjectLine.Agent>,
)

internal fun catalogListingsOf(
    targets: List<LaunchableTarget>,
    snapshots: Map<String, ProjectSnapshot>,
    gateways: List<GatewaySource>,
    created: Map<String, List<SessionSummary>>,
): CatalogListings {
    val byId = targets.associateBy { it.id }
    val gatewayTargets = targets.filterIsInstance<LaunchableTarget.GatewayAgent>()
    val projects =
        gateways.flatMap { gateway ->
            snapshots[gateway.id]?.let { projectsOf(gateway, it, gatewayTargets, created) }.orEmpty()
        }
    val stored = snapshots.values.flatMap { it.listings.values.flatten() }
    val listed = catalogChatsOf(targets, snapshots, stored, created)
    val agentStatuses =
        gatewayTargets
            .mapNotNull { target ->
                snapshots[target.gatewaySource.id]?.statuses?.get(target.binding.agentId)?.let { target.id to it }
            }.toMap()
    return CatalogListings(
        byId,
        snapshots,
        projects,
        listedSessionRows(byId, snapshots, listed, projects),
        agentStatuses,
    )
}

private fun listedSessionRows(
    targets: Map<String, LaunchableTarget>,
    snapshots: Map<String, ProjectSnapshot>,
    listed: List<SessionSummary>,
    projects: List<ProjectSummary>,
): List<SessionActivityRow> {
    val confirmed = confirmedChatsOf(projects, targets.values)
    val listedById = confirmed.toMutableMap()
    listed.forEach { summary ->
        val key = chatIdFor(summary.serverId, summary.id)
        val fromProject = confirmed[key]
        listedById[key] =
            summary.copy(
                cwd = summary.cwd ?: fromProject?.cwd,
                title = summary.title ?: fromProject?.title,
                updatedAt = listOfNotNull(summary.updatedAt, fromProject?.updatedAt).maxOrNull(),
            )
    }
    val membership =
        projects
            .flatMap { project ->
                project.chats.map { chat ->
                    gatewayChatKey(chat.target, chat.summary.id) to
                        (project.repo to chat.worktree)
                }
            }.toMap()
    return expandGatewayBindings(listedById, targets).values.mapNotNull { summary ->
        val target = targets[summary.serverId] ?: return@mapNotNull null
        val gateway = target as? LaunchableTarget.GatewayAgent
        val place = gateway?.let { membership[gatewayChatKey(it, summary.id)] }
        if (gateway != null && place == null && !hasKnownLocation(gateway, summary, snapshots)) return@mapNotNull null
        if (visibleChats(target, snapshots, listOf(summary)).isEmpty()) return@mapNotNull null
        SessionActivityRow(summary, target, TurnActivity(), place?.first, place?.second, canResume = true)
    }
}

private fun expandGatewayBindings(
    listed: Map<String, SessionSummary>,
    targets: Map<String, LaunchableTarget>,
): Map<String, SessionSummary> {
    val bindings =
        targets.values
            .filterIsInstance<LaunchableTarget.GatewayAgent>()
            .groupBy { it.gatewaySource.id to it.binding.agentId }
    return listed.toMutableMap().apply {
        listed.values.forEach { summary ->
            val target = targets[summary.serverId] as? LaunchableTarget.GatewayAgent ?: return@forEach
            bindings[target.gatewaySource.id to target.binding.agentId].orEmpty().forEach { alias ->
                putIfAbsent(chatIdFor(alias.id, summary.id), summary.copy(serverId = alias.id))
            }
        }
    }
}

private fun hasKnownLocation(
    target: LaunchableTarget.GatewayAgent,
    summary: SessionSummary,
    snapshots: Map<String, ProjectSnapshot>,
): Boolean = !summary.cwd.isNullOrBlank() || snapshots[target.gatewaySource.id]?.missingPaths.isNullOrEmpty()

internal fun CatalogListings.sessionRows(
    turns: CatalogTurnActivity,
    deleted: Set<Triple<String, String, String>>,
): List<SessionActivityRow> {
    val listedKeys = listed.mapTo(HashSet()) { chatIdFor(it.target.id, it.summary.id) }
    val provisional = provisionalChatsOf(targets, snapshots, listedKeys, turns).values
    val rows =
        listed +
            provisional.map { summary ->
                SessionActivityRow(
                    summary,
                    targets.getValue(summary.serverId),
                    TurnActivity(),
                    null,
                    null,
                    canResume = false,
                )
            }
    return rows.mapNotNull { row ->
        val key = chatIdFor(row.target.id, row.summary.id)
        row.takeUnless { catalogChatKey(row.target, row.target.id, row.summary.id) in deleted }?.copy(
            activity =
                turns.statuses[key] ?: TurnActivity(),
        )
    }
}

private fun confirmedChatsOf(
    projects: List<ProjectSummary>,
    targets: Collection<LaunchableTarget>,
): Map<String, SessionSummary> {
    val bindings =
        targets
            .filterIsInstance<LaunchableTarget.GatewayAgent>()
            .groupBy { it.gatewaySource.id to it.binding.agentId }
    return projects
        .flatMap { project ->
            project.chats.flatMap { chat ->
                bindings[project.gateway.id to chat.target.binding.agentId].orEmpty().map { alias ->
                    val summary = chat.summary.copy(serverId = alias.id)
                    chatIdFor(alias.id, summary.id) to summary
                }
            }
        }.toMap()
}

internal fun List<SessionActivityRow>.canonicalRows(): List<SessionActivityRow> {
    val owners =
        filter { it.target is LaunchableTarget.GatewayAgent }
            .groupBy { gatewayChatKey(it.target as LaunchableTarget.GatewayAgent, it.summary.id) }
            .mapValues { (_, rows) ->
                rows.minWith(
                    compareBy({ (it.target as LaunchableTarget.GatewayAgent).binding.createdAt }, { it.target.id }),
                )
            }
    return filter { row ->
        val target = row.target as? LaunchableTarget.GatewayAgent
        target == null || owners[gatewayChatKey(target, row.summary.id)]?.target?.id == target.id
    }
}

internal fun catalogChatKey(
    target: LaunchableTarget?,
    targetId: String,
    sessionId: String,
): Triple<String, String, String> =
    if (target is LaunchableTarget.GatewayAgent) gatewayChatKey(target, sessionId) else Triple("", targetId, sessionId)

private fun gatewayChatKey(
    target: LaunchableTarget.GatewayAgent,
    sessionId: String,
): Triple<String, String, String> = Triple(target.gatewaySource.id, target.binding.agentId, sessionId)

internal fun List<ProjectSummary>.withSessionActivity(rows: List<SessionActivityRow>): List<ProjectSummary> {
    val canonical =
        rows
            .canonicalRows()
            .mapNotNull { row ->
                val target = row.target as? LaunchableTarget.GatewayAgent ?: return@mapNotNull null
                gatewayChatKey(target, row.summary.id) to
                    ProjectChat(row.summary, target, row.worktreePath, row.activity)
            }.toMap()
    return map { project ->
        val chats =
            project.chats
                .mapNotNull { canonical[gatewayChatKey(it.target, it.summary.id)] }
                .distinctBy { chatIdFor(it.target.id, it.summary.id) }
                .sortedWith(projectChatOrder)
        project.copy(chats = chats, updatedAt = chats.mapNotNull { it.summary.updatedAt }.maxOrNull())
    }
}

private val projectChatOrder =
    sessionActivityOrder<ProjectChat>(
        { it.activity.status },
        { it.summary.updatedAt },
        { it.target.id },
        { it.summary.id },
    )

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
            val summary = SessionSummary(id = key.substringAfter('/'), serverId = serverId)
            if (target is LaunchableTarget.GatewayAgent &&
                !hasKnownLocation(target, summary, snapshots)
            ) {
                return@mapNotNull null
            }
            visibleChats(target, snapshots, listOf(summary)).singleOrNull()?.let { key to it }
        }.toMap()

/** Confirmed filesystem removals remain authoritative across stale per-agent listings. */
internal fun visibleChats(
    target: LaunchableTarget?,
    snapshots: Map<String, ProjectSnapshot>,
    chats: List<SessionSummary>,
): List<SessionSummary> {
    val localHidden = snapshots["agent-${target?.id}"]?.suppressed?.get(target?.id).orEmpty()
    if (target !is LaunchableTarget.GatewayAgent) return chats.filterNot { it.id in localHidden }
    val snapshot = snapshots[target.gatewaySource.id] ?: return chats.filterNot { it.id in localHidden }
    val paths = snapshot.missingPaths.values.flatten()
    val hidden = snapshot.suppressed[target.binding.agentId].orEmpty()
    return chats.filterNot { chat ->
        chat.id in hidden || chat.id in localHidden || chat.cwd?.let { cwd -> paths.any { isInside(cwd, it) } } == true
    }
}
