package com.tamimarafat.ferngeist.feature.chat.ui.transcript

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.core.common.ui.loading.LoadingIndicator
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.feature.chat.ChatState
import com.tamimarafat.ferngeist.feature.chat.R
import com.tamimarafat.ferngeist.feature.chat.latestPlanSegmentId
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownHost
import com.tamimarafat.ferngeist.feature.chat.ui.ChatEmptyHero
import com.tamimarafat.ferngeist.feature.chat.ui.scroll.BOTTOM_SPACER_KEY
import com.tamimarafat.ferngeist.feature.chat.ui.scroll.ChatScrollHandle
import com.tamimarafat.ferngeist.feature.chat.ui.scroll.RunwaySpacer
import com.tamimarafat.ferngeist.feature.chat.ui.scroll.of
import com.tamimarafat.ferngeist.feature.chat.ui.scroll.rememberRunway
import com.tamimarafat.ferngeist.feature.chat.ui.transcript.seam.TranscriptSeam
import com.tamimarafat.ferngeist.feature.chat.ui.turnWorkingTree

@Composable
internal fun ChatMessageList(
    state: ChatState,
    scroll: ChatScrollHandle,
    appBarScrollConnection: NestedScrollConnection,
    renderedLastMessageId: String?,
    listTopPadding: Dp,
    listBottomPadding: () -> Dp,
    onThoughtClick: (String) -> Unit,
    onToolCallClick: (String) -> Unit,
    host: MarkdownHost,
    onRetryMessage: ((String) -> Unit)? = null,
    onLoadOlderHistory: () -> Unit = {},
) {
    val listState = scroll.listState
    val allMessages = state.messages
    val itemKey: (ChatMessage) -> String = { state.listKeys[it.id] ?: it.id }
    // Leave room for the first turn to clear the bar's fade.
    val contentTop = listTopPadding + 16.dp
    val window = rememberMessageWindow(state, allMessages, scroll, onLoadOlderHistory)
    val windowed = window.messages
    val rows = window.rows
    SideEffect { scroll.rows = rows }
    val promptHeights = remember { mutableStateMapOf<String, Int>() }
    val fadePx = with(LocalDensity.current) { pinnedPromptFadeDistance.roundToPx() }
    val runway = rememberRunway(scroll, windowed, itemKey, listBottomPadding())
    val workingTree = state.git.turnWorkingTree()
    val latestPlanId = remember(allMessages) { allMessages.latestPlanSegmentId() }
    val transcriptHost = remember(host, latestPlanId) { host.copy(latestPlanId = latestPlanId) }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier =
                Modifier
                    .widthIn(max = 720.dp)
                    .align(Alignment.TopCenter)
                    .nestedScroll(scroll.userScrollDetector)
                    // The app bar is driven by this list alone. Attaching the app bar's
                    // connection at the Scaffold instead would also capture the scroll of any
                    // other Scaffold descendant — notably the composer's text field, which
                    // floats over this list as a sibling — and collapse the bar instead of
                    // scrolling the text.
                    .nestedScroll(appBarScrollConnection),
            contentPadding = PaddingValues(start = 16.dp, top = contentTop, end = 16.dp, bottom = 0.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            leadingItems(window, state)
            // A turn runs that the reply does not show (a gateway turn, or one a drop left
            // unresolved): its tail reads live, never closed.
            val turnUnshown = state.turnRunning && state.messages.lastOrNull()?.isStreaming != true
            // Every row is a turn, so any slot reuses any other; replies keep their remembered state by id.
            items(items = rows.turns, key = { itemKey(it.first) }, contentType = { "turn" }) { turn ->
                val key = itemKey(turn.first)
                val isLast = turn.last.id == renderedLastMessageId
                TurnItem(
                    turn = turn,
                    isLast = isLast,
                    awaitingHydration = isLast && (state.awaitingHydration || turnUnshown),
                    markdownDocuments = state.markdownDocuments,
                    workingTree = if (isLast) workingTree else emptyList(),
                    runway = runway.of(key, scroll.following),
                    onPromptHeight = { promptHeights[key] = it },
                    onThoughtClick = onThoughtClick,
                    onToolCallClick = onToolCallClick,
                    onRetryMessage = onRetryMessage,
                    host = transcriptHost,
                    rails = scroll.activeRails,
                )
            }
            item(key = BOTTOM_SPACER_KEY) { RunwaySpacer(runway) }
        }
        PinnedPromptOverlays(rows, promptHeights, itemKey, scroll, contentTop, fadePx)
        AnimatedVisibility(
            visible = state.isNewChat && allMessages.isEmpty() && state.pendingMessages.isEmpty(),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            ChatEmptyHero(iconUrl = state.iconUrl)
        }
    }
}

/** The rows above the transcript: the resumed-session seam, then the control that loads older history. */
private fun LazyListScope.leadingItems(
    window: MessageWindow,
    state: ChatState,
) {
    if (window.rows.resumedSession) {
        item(key = "__resumed_session_notice") {
            TranscriptSeam(stringResource(R.string.chat_resumed_session))
        }
    }
    if (window.rows.hasOlder) {
        item(key = "__load_older") {
            LoadOlderRow(window, ready = state.isSessionReady, loading = state.loadingOlderHistory)
        }
    }
}

/**
 * Older messages load as soon as this row is composed, which is when the reader nears the top:
 * first those the window holds back, then pages from the gateway, which need a ready session.
 * Loading moves the first turn, so a row still in sight then asks again.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LoadOlderRow(
    window: MessageWindow,
    ready: Boolean,
    loading: Boolean,
) {
    val label = stringResource(R.string.chat_load_earlier)
    if (ready || !window.historyAbove) {
        LaunchedEffect(window.messages.firstOrNull()?.id) {
            // A frame lets the list hold the reader's place, which takes this row out of sight.
            // Loading before that reads the row as still in sight and loads twice.
            withFrameNanos {}
            window.loadOlder()
        }
    }
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        if (loading && window.historyAbove) {
            LoadingIndicator(Modifier.size(48.dp).semantics { contentDescription = label })
        } else {
            OutlinedButton(onClick = window.loadOlder, modifier = Modifier.fillMaxWidth()) {
                Text(text = label)
            }
        }
    }
}
