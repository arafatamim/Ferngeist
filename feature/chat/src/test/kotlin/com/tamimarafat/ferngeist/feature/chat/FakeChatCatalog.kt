package com.tamimarafat.ferngeist.feature.chat

import com.tamimarafat.ferngeist.core.model.LaunchableTarget
import com.tamimarafat.ferngeist.core.model.ServerConfig
import com.tamimarafat.ferngeist.core.model.SessionActivityRow
import com.tamimarafat.ferngeist.core.model.SessionSummary
import com.tamimarafat.ferngeist.core.model.TurnActivity
import com.tamimarafat.ferngeist.core.model.chatIdFor
import com.tamimarafat.ferngeist.core.model.repository.ChatCatalog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** In-memory session repository stub. */
class FakeChatCatalog : ChatCatalog {
    private val listings = MutableStateFlow<Map<String, List<SessionSummary>>>(emptyMap())
    val activities = MutableStateFlow<Map<String, TurnActivity>>(emptyMap())

    /** Test hook: sets the session list emitted for a server. */
    fun setSessions(
        serverId: String,
        sessions: List<SessionSummary>,
    ) {
        listings.update { it + (serverId to sessions) }
    }

    override fun getSessions(serverId: String): Flow<List<SessionSummary>> = listings.map { it[serverId].orEmpty() }

    override fun observeSessionActivity(): Flow<List<SessionActivityRow>> =
        combine(listings, activities) { rows, statuses ->
            rows.flatMap { (targetId, sessions) ->
                val target = LaunchableTarget.Manual(ServerConfig(id = targetId, name = targetId, host = ""))
                sessions.map { summary ->
                    SessionActivityRow(
                        summary = summary,
                        target = target,
                        activity = statuses[chatIdFor(targetId, summary.id)] ?: TurnActivity(),
                        projectPath = null,
                        worktreePath = null,
                        canResume = true,
                    )
                }
            }
        }

    override suspend fun getSession(
        serverId: String,
        sessionId: String,
    ): SessionSummary? = null

    override fun chatCreated(
        serverId: String,
        summary: SessionSummary,
    ) = Unit

    override suspend fun deleteSession(
        serverId: String,
        sessionId: String,
    ) = Unit

    override suspend fun clearSessions(serverId: String) = Unit

    override suspend fun recordListing(
        serverId: String,
        sessions: List<SessionSummary>,
    ) = Unit
}
