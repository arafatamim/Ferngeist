package com.tamimarafat.ferngeist.feature.chat.ui.transcript.seam

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.core.model.ChatNotice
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
