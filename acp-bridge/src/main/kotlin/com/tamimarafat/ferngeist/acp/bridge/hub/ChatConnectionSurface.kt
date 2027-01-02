package com.tamimarafat.ferngeist.acp.bridge.hub

import com.tamimarafat.ferngeist.acp.bridge.connection.AcpConnection
import com.tamimarafat.ferngeist.acp.bridge.session.SessionSnapshot
import kotlinx.coroutines.flow.StateFlow

/**
 * What a chat connection reports about itself when it registers: the gateway binding and
 * directory it was opened with, live probes of its transport, and the manager it owns.
 */
data class ChatRegistration(
    val gatewaySessionId: String?,
    val gatewaySourceId: String,
    val agentId: String,
    val cwd: String,
    val isConnected: () -> Boolean,
    val isStreaming: () -> Boolean,
    val manager: AcpConnection? = null,
    val snapshot: StateFlow<SessionSnapshot>? = null,
)

/**
 * The [ChatConnectionHub] operations a chat session depends on: attendance
 * (register/abandon/refresh) and each chat's last state for a first paint.
 *
 * Extracted behind this seam so the facade's attendance behavior is testable
 * against a recording fake without constructing a live hub, and so
 * [com.tamimarafat.ferngeist.acp.bridge.facade.AcpChatSessionFacade] and its
 * factory depend on the narrow surface they use instead of the full hub
 * (presence flows, listing seam, aggregates all stay hub-side).
 *
 * Implemented only by [ChatConnectionHub] in production; the interface exists
 * for the test seam, not for polymorphism.
 */

interface ChatConnectionSurface {
    /**
     * The connection of [sessionId]'s chat: the one it has, even while that is still opening, or a
     * new one tracked as pending until [register] promotes it. Each session it attaches shows the
     * hub's runtime for that chat.
     */
    fun chatManagerFor(
        serverId: String,
        sessionId: String,
    ): AcpConnection

    /**
     * Gives up a [chatManagerFor] manager that never registered (failed spawn, cleared screen);
     * it is released once every facade that took it has.
     */
    fun abandon(manager: AcpConnection)

    /** The ACP session ids of every chat the hub tracks, restored cold ones included. */
    fun trackedSessionIds(): Set<String>

    /**
     * The chat's last state, for its first paint: its runtime's, which outlives eviction and
     * screen close, or the one it saved before the process died. Null when it has neither.
     */
    suspend fun lastSnapshot(
        serverId: String,
        sessionId: String,
    ): SessionSnapshot?

    /**
     * Tracks (or re-attaches) a chat connection, evicting pooled idle entries
     * while at capacity. Returns the stable chat id.
     */
    fun register(
        serverId: String,
        sessionId: String,
        registration: ChatRegistration,
    ): String

    /** Recomputes screen presence from the entry table; call after transport changes. */
    fun refresh()

    /**
     * Reads the agent's current title for one session over a live listing
     * transport, or null when it is not knowable.
     *
     * An open chat calls this once its first response finishes, because some
     * agents generate a title server-side but never push it over
     * `session_info_update` — it only shows up in a `session/list` response.
     *
     * Read-only: unlike the listing seam, this never writes the session table.
     * Null means "no title to apply" (agent cannot list, no live transport, the
     * request failed, or the session has no title yet) — never an error.
     */
    suspend fun resolveSessionTitle(
        serverId: String,
        sessionId: String,
        cwd: String?,
    ): String?
}
