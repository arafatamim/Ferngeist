package com.tamimarafat.ferngeist.feature.chat.ui.transcript.seam

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.core.model.ChatNotice
import com.tamimarafat.ferngeist.feature.chat.ChatState
import com.tamimarafat.ferngeist.feature.chat.R
import com.tamimarafat.ferngeist.feature.chat.ui.scroll.ActiveRails

/** An agent notice where it arrived: the title on a seam, the description folded under it. */
@Composable
internal fun NoticeSeam(
    notice: ChatNotice,
    rails: ActiveRails?,
) {
    val detail: (@Composable () -> Unit)? =
        notice.description?.takeIf { it.isNotBlank() }?.let { description ->
            {
                SelectionContainer {
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    )
                }
            }
        }
    FoldingSeam(key = notice.id, rails = rails, detail = detail) { expanded, onToggle ->
        TranscriptSeam(
            label = notice.title,
            expanded = expanded,
            onToggle = onToggle,
            icon = severityIcon(notice.severity),
            iconLabel = severityLabel(notice.severity),
        )
    }
}

/**
 * Says a notice that arrives while the chat is open. It sits outside the lazy transcript, so one
 * that lands off screen is still said. Unseen itself.
 */
@Composable
internal fun NoticeAnnouncer(
    state: ChatState,
    modifier: Modifier = Modifier,
) {
    // A new chat has no history, so a notice sent while it is being created is news too.
    val loading = !state.isNewChat && (state.isLoading || state.awaitingHydration)
    val latest = if (loading) null else state.messages.lastOrNull { it.notice != null }?.notice
    // The one already there when the chat finished loading is history.
    val history = remember(loading) { latest?.id }
    // shortcut: a notice worded like the one before it is not said again, since the text is unchanged.
    val said = latest?.takeIf { it.id != history }?.let { "${severityLabel(it.severity)}: ${it.title}" }.orEmpty()
    // Accessibility drops a node without a size.
    Spacer(
        modifier =
            modifier.size(1.dp).semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = said
            },
    )
}

private fun severityIcon(severity: String): ImageVector =
    when (severity) {
        ChatNotice.ERROR -> Icons.Rounded.ErrorOutline
        ChatNotice.WARNING -> Icons.Rounded.WarningAmber
        else -> Icons.Rounded.Info
    }

@Composable
@ReadOnlyComposable
private fun severityLabel(severity: String): String =
    stringResource(
        when (severity) {
            ChatNotice.ERROR -> R.string.chat_notice_error
            ChatNotice.WARNING -> R.string.chat_notice_warning
            ChatNotice.INFO -> R.string.chat_notice_info
            else -> R.string.chat_notice_other
        },
    )
