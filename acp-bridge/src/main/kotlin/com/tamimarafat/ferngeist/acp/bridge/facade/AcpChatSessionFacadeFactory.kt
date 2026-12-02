package com.tamimarafat.ferngeist.acp.bridge.facade

import com.tamimarafat.ferngeist.acp.bridge.connection.gateway.LaunchRepositories
import com.tamimarafat.ferngeist.acp.bridge.hub.ChatConnectionSurface
import com.tamimarafat.ferngeist.core.model.ChatSessionFacade
import com.tamimarafat.ferngeist.core.model.ChatSessionFacadeFactory
import com.tamimarafat.ferngeist.core.model.TurnActivity
import com.tamimarafat.ferngeist.core.model.chatIdFor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/**
 * ACP-backed implementation of [ChatSessionFacadeFactory].
 *
 * Keeps ACP wiring outside the feature layer while still allowing the
 * ViewModel to create a per-session facade using runtime parameters. Chat
 * managers are acquired from the shared hub (a [ChatConnectionSurface]
 * implemented by [com.tamimarafat.ferngeist.acp.bridge.hub.ChatConnectionHub]),
 * which owns their lifetime: a returning screen reuses the live transport
 * instead of reconnecting, so backgrounded chats keep streaming (hot cap 3,
 * never evicting a streaming chat). The hub tears managers down on eviction
 * or explicit close.
 */
class AcpChatSessionFacadeFactory(
    private val hub: ChatConnectionSurface,
    /** See [com.tamimarafat.ferngeist.acp.bridge.catalog.project.ProjectCatalog.gatewayTurnStatuses]. */
    private val gatewayTurns: StateFlow<Map<String, TurnActivity>>,
    private val repositories: LaunchRepositories,
) : ChatSessionFacadeFactory {
    override fun create(
        scope: CoroutineScope,
        serverId: String,
        sessionId: String,
        cwd: String,
    ): ChatSessionFacade {
        val chatId = chatIdFor(serverId, sessionId)
        val existing = hub.managerFor(chatId)
        val manager = existing ?: hub.acquireChatManager(serverId)
        return AcpChatSessionFacade(
            scope = scope,
            connectionManager = manager,
            repositories = repositories,
            opening =
                ChatOpening(serverId = serverId, sessionId = sessionId, cwd = cwd),
            hub = hub,
            gatewayTurns = gatewayTurns,
        )
    }
}
