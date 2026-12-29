package com.tamimarafat.ferngeist.acp.bridge.hub

import com.tamimarafat.ferngeist.acp.bridge.catalog.turns.activeTurnStatuses
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpConnection
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpConnectionState
import com.tamimarafat.ferngeist.acp.bridge.connection.sessionAttachRpc
import com.tamimarafat.ferngeist.acp.bridge.session.SessionLoadState
import com.tamimarafat.ferngeist.acp.bridge.session.SessionSnapshot
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlin.time.Duration.Companion.minutes

/** Long enough that stepping away between prompts keeps the chat connected. */
internal val idleTimeout = 15.minutes

/**
 * Hangs up a chat nobody is viewing once its agent has been quiet for [idleTimeout].
 * The gateway session is left to the gateway, so a chat opened again soon finds its agent running.
 *
 * shortcut: the wait does not advance while the device sleeps, so a hang-up can come late; use an
 * alarm if the gateway session has to be freed on time.
 */
class IdleDisconnect(
    private val appInForeground: StateFlow<Boolean>,
) {
    private class Moment(
        val onScreen: Boolean,
        val viewed: Boolean,
        val connected: Boolean,
        val snapshot: SessionSnapshot,
    )

    /** Every change restarts the wait, so any update from the agent counts as activity. */
    internal suspend fun watch(
        connection: AcpConnection,
        snapshot: StateFlow<SessionSnapshot>,
        onScreen: Flow<Boolean>,
    ) {
        // Only a chat still on screen asks for its connection back: any other reconnects as it opens.
        var reopenWhenViewed = false
        combine(appInForeground, onScreen, connection.connectionState, snapshot) { foreground, open, state, latest ->
            Moment(open, viewed = open && foreground, connected = state is AcpConnectionState.Connected, latest)
        }.collectLatest { now ->
            reopenWhenViewed = reopenWhenViewed && now.onScreen
            if (now.viewed && reopenWhenViewed) {
                reopenWhenViewed = false
                connection.requestReopen()
            }
            if (now.viewed || !now.connected || now.snapshot.isBusy()) return@collectLatest
            delay(idleTimeout)
            // An agent with no way back into a session would lose the chat with its connection.
            if (connection.agentCapabilities.value?.sessionAttachRpc() == null) return@collectLatest
            reopenWhenViewed = now.onScreen
            connection.disconnect()
        }
    }
}

private fun SessionSnapshot.isBusy(): Boolean =
    isStreaming || turnUnresolved || loadState == SessionLoadState.HYDRATING || turnStatus in activeTurnStatuses
