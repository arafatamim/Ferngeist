package com.tamimarafat.ferngeist.feature.chat.ui.scroll

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.feature.chat.ChatScrollSnapshot
import com.tamimarafat.ferngeist.feature.chat.ui.transcript.TranscriptRows
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first

/**
 * Creates the transcript's [ChatScrollHandle] and runs its follow loop, restore and persistence.
 *
 * @param restoredScrollSnapshot snapshot to restore from (null = fresh session)
 * @param restoreReady true when messages are loaded and ready for scroll restoration
 * @param partialHistory true while older turns are still on the gateway
 */
@Composable
internal fun rememberChatScrollState(
    sessionId: String,
    renderedMessages: List<ChatMessage>,
    activelyStreaming: Boolean,
    restoredScrollSnapshot: ChatScrollSnapshot?,
    restoreReady: Boolean,
    partialHistory: Boolean,
    onScrollSnapshotChange: (ChatScrollSnapshot) -> Unit,
): ChatScrollHandle {
    val handle = remember(sessionId) { ChatScrollHandle(LazyListState()) }
    val listState = handle.listState
    val density = LocalDensity.current
    val restoreKey = restoredScrollSnapshot?.savedAt
    // Applied before the SideEffect below, so the first onMessages already sees a pending restore.
    DisposableEffect(sessionId, restoreKey) {
        handle.restorePending = restoredScrollSnapshot != null && !handle.restoreConsumed
        onDispose {}
    }
    SideEffect {
        handle.onMessages(renderedMessages)
        handle.live = activelyStreaming
        handle.relatchPx = with(density) { relatchDistance.toPx() }
    }
    LaunchedEffect(handle) { handle.follow() }
    LaunchedEffect(handle) { handle.relatch() }
    LaunchedEffect(handle) { handle.watchEnd() }
    // The viewport is measured in pixels; snapshots record it in dp so the value stays
    // comparable across a fold or rotate (density can change with the display).
    val viewportWidthDp = {
        with(density) {
            listState.layoutInfo.viewportSize.width
                .toDp()
                .value
                .toInt()
        }
    }
    val currentOnScrollSnapshotChange by rememberUpdatedState(onScrollSnapshotChange)
    LaunchedEffect(handle, renderedMessages) {
        observePersistence(handle, viewportWidthDp) { currentOnScrollSnapshotChange(it) }
    }
    LaunchedEffect(handle, restoreReady, restoreKey) {
        if (!restoreReady || !handle.restorePending || renderedMessages.isEmpty()) return@LaunchedEffect
        val snapshot = restoredScrollSnapshot ?: return@LaunchedEffect
        val rows = snapshotFlow { handle.rows }.first { it != null } ?: return@LaunchedEffect
        val row = rows.restoredRow(snapshot, partialHistory)
        handle.restore(
            index = row ?: rows.endIndex,
            offset = { if (row == null) 0 else snapshot.offsetForRestore(viewportWidthDp()).coerceAtLeast(0) },
            isFollowing = row == null || snapshot.isFollowing,
        )
    }
    return handle
}

/** The row to reopen at, or null to open at the newest turn. */
internal fun TranscriptRows.restoredRow(
    snapshot: ChatScrollSnapshot,
    partialHistory: Boolean,
): Int? {
    val anchor = snapshot.anchorMessageId
    val anchored = anchor?.let(::rowOfMessage)
    // A tail load leaves out turns the saved index counted, so it would point at another turn.
    if (anchored == null && anchor != null && partialHistory) return null
    return anchored ?: snapshot.firstVisibleItemIndex.coerceIn(0, endIndex)
}

@OptIn(kotlinx.coroutines.FlowPreview::class)
private suspend fun observePersistence(
    handle: ChatScrollHandle,
    viewportWidthDp: () -> Int,
    onScrollSnapshotChange: (ChatScrollSnapshot) -> Unit,
) {
    val listState = handle.listState
    snapshotFlow {
        val rows = handle.rows ?: return@snapshotFlow null
        if (rows.turns.isEmpty() || handle.restorePending) return@snapshotFlow null
        val idx = listState.firstVisibleItemIndex
        ChatScrollSnapshot(
            anchorMessageId = rows.turnAt(idx)?.first?.id,
            firstVisibleItemIndex = idx,
            firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
            isFollowing = handle.following,
            savedAt = 0L,
            containerWidthDp = viewportWidthDp(),
        )
    }.distinctUntilChanged()
        .debounce(SCROLL_DEBOUNCE_MS)
        .collect { observation ->
            observation ?: return@collect
            handle.restoreConsumed = true
            onScrollSnapshotChange(observation.copy(savedAt = System.currentTimeMillis()))
        }
}

private const val SCROLL_DEBOUNCE_MS = 1000L
