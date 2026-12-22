package com.tamimarafat.ferngeist.feature.chat.openui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownHost

/**
 * Draws the components in one fenced `openui` block in order. [fallback] renders the raw code
 * block when the JSON is invalid or carries no supported component, so a bad component never
 * costs the surrounding text answer.
 */
@Composable
internal fun OpenUiBlock(
    literal: String,
    host: MarkdownHost,
    modifier: Modifier = Modifier,
    fallback: @Composable () -> Unit,
) {
    val components = remember(literal) { parseOpenUi(literal) }
    if (components.isEmpty()) {
        fallback()
        return
    }
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        components.forEachIndexed { index, component ->
            key(index, component) {
                when (component) {
                    is OpenUiComponent.Chart -> OpenUiChartCard(component)
                    is OpenUiComponent.Architecture -> OpenUiArchitectureCard(component, host)
                    is OpenUiComponent.SuggestedReplies -> OpenUiSuggestedReplies(component, host)
                }
            }
        }
    }
}

/** Suggested reply chips; a tap fills the composer through [MarkdownHost.onSuggestedReply] only. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OpenUiSuggestedReplies(
    component: OpenUiComponent.SuggestedReplies,
    host: MarkdownHost,
    modifier: Modifier = Modifier,
) {
    val onReply = host.onSuggestedReply
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        component.replies.forEach { reply ->
            SuggestionChip(
                onClick = { onReply?.invoke(reply) },
                enabled = onReply != null,
                label = { Text(reply) },
            )
        }
    }
}
