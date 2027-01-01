package com.tamimarafat.ferngeist.feature.chat.ui.transcript

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.feature.chat.ChatState
import com.tamimarafat.ferngeist.feature.chat.ui.scroll.ChatScrollHandle

private const val INITIAL_WINDOW = 50
private const val WINDOW_STEP = 50

internal class MessageWindow(
    val messages: List<ChatMessage>,
    val rows: TranscriptRows,
    val loadOlder: () -> Unit,
    /** The window starts at the transcript's first message, and the gateway has older ones. */
    val historyAbove: Boolean,
)

/**
 * The transcript slice the list shows: from its oldest shown message to the end. Held by id, not
 * by size: a size window drops its top message for every new one, and the message being read
 * could slide out from under the reader. Unset (or gone) falls back to the last INITIAL_WINDOW.
 * A window that reached the first message keeps reaching it, so a history page shows.
 *
 * Older messages come from the transcript first, then from [onLoadOlderHistory].
 */
@Composable
internal fun rememberMessageWindow(
    state: ChatState,
    allMessages: List<ChatMessage>,
    scroll: ChatScrollHandle,
    onLoadOlderHistory: () -> Unit,
): MessageWindow {
    var oldestShownId by rememberSaveable(state.serverId) { mutableStateOf<String?>(null) }
    var firstId by rememberSaveable(state.serverId) { mutableStateOf<String?>(null) }
    val restoreId = state.restoredScrollSnapshot?.anchorMessageId.takeUnless { scroll.restoreConsumed }
    val start =
        remember(allMessages, oldestShownId, restoreId) {
            val fallback = (allMessages.size - INITIAL_WINDOW).coerceAtLeast(0)
            val anchor = allMessages.indexOfFirst { it.id == restoreId }.takeIf { it >= 0 } ?: fallback
            val shown = allMessages.indexOfFirst { it.id == oldestShownId }
            val index =
                when {
                    shown < 0 -> minOf(anchor, fallback)
                    oldestShownId == firstId -> 0
                    else -> shown
                }
            if (allMessages.isEmpty()) 0 else allMessages.turnStart(index)
        }
    val windowed = remember(allMessages, start) { allMessages.drop(start) }
    if (!state.isLoading && windowed.isNotEmpty()) {
        val oldest = windowed.first().id
        val first = allMessages.first().id
        SideEffect {
            oldestShownId = oldest
            firstId = first
        }
    }
    val rows =
        remember(windowed, start, state.resumedSession, state.hasOlderHistory) {
            TranscriptRows(
                resumedSession = state.resumedSession,
                hasOlder = start > 0 || state.hasOlderHistory,
                turns = windowed.toTurns(),
            )
        }
    return MessageWindow(
        messages = windowed,
        rows = rows,
        loadOlder = {
            if (start > 0) {
                oldestShownId = allMessages[allMessages.turnStart((start - WINDOW_STEP).coerceAtLeast(0))].id
            } else {
                onLoadOlderHistory()
            }
        },
        historyAbove = start == 0 && state.hasOlderHistory,
    )
}
