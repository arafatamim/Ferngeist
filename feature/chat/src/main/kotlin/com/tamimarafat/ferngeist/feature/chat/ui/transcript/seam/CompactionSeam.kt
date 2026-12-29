package com.tamimarafat.ferngeist.feature.chat.ui.transcript.seam

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.core.model.ChatCompaction
import com.tamimarafat.ferngeist.core.model.ChatImageData
import com.tamimarafat.ferngeist.feature.chat.R
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownHost
import com.tamimarafat.ferngeist.feature.chat.ui.ImageFullscreenViewer
import com.tamimarafat.ferngeist.feature.chat.ui.details.ContentBlockRuns
import com.tamimarafat.ferngeist.feature.chat.ui.scroll.ActiveRails

/** A context compaction in the transcript: its status on a seam, the retained summary folded under it. */
@Composable
internal fun CompactionSeam(
    compaction: ChatCompaction,
    host: MarkdownHost,
    rails: ActiveRails?,
) {
    val error = compaction.error?.takeIf { it.isNotBlank() }
    val hasDetail = error != null || compaction.summary.isNotEmpty()
    val detail: (@Composable () -> Unit)? =
        if (hasDetail) {
            { CompactionDetail(compaction, error, host) }
        } else {
            null
        }
    FoldingSeam(key = compaction.id, rails = rails, detail = detail) { expanded, onToggle ->
        TranscriptSeam(
            label = stringResource(compactionLabel(compaction.status)),
            expanded = expanded,
            onToggle = onToggle,
            icon = Icons.Rounded.Info,
        )
    }
}

@Composable
private fun CompactionDetail(
    compaction: ChatCompaction,
    error: String?,
    host: MarkdownHost,
) {
    var fullscreenImage by remember { mutableStateOf<ChatImageData?>(null) }
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (error != null) {
            Text(
                text = error,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        ContentBlockRuns(compaction.summary, host, onImageClick = { fullscreenImage = it })
    }
    fullscreenImage?.let { image -> ImageFullscreenViewer(image = image, onDismiss = { fullscreenImage = null }) }
}

private fun compactionLabel(status: String): Int =
    when (status) {
        ChatCompaction.IN_PROGRESS -> R.string.chat_compaction_in_progress
        ChatCompaction.COMPLETED -> R.string.chat_compaction_completed
        ChatCompaction.FAILED -> R.string.chat_compaction_failed
        ChatCompaction.CANCELLED -> R.string.chat_compaction_cancelled
        else -> R.string.chat_compaction_unknown
    }
