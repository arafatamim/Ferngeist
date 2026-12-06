package com.tamimarafat.ferngeist.feature.chat.genui.replies

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.feature.chat.R
import com.tamimarafat.ferngeist.genui.GenUiValue

/** Fills the composer draft with a suggested reply; null in hosts without a composer (file previews). */
internal val LocalReplyDraft = staticCompositionLocalOf<((String) -> Unit)?> { null }

/**
 * Draws a `SuggestedReplies` component as chips that fill the composer's draft. A tap never sends:
 * the user edits and sends with the normal button. Without a host the chips still show, disabled,
 * so a file preview's fence stays readable. An invalid or over-limit list draws nothing at all —
 * the reply's text already stands on its own.
 *
 * The chips carry the stream's only accent: a tonal, full-round pill reads as a control beside the
 * prose without shouting, and the chip keeps its 32dp body inside the component's 48dp touch
 * target.
 */
@Composable
internal fun ReplyChips(component: GenUiValue.Component) {
    val parse = remember(component) { parseReplies(component) }
    val onReply = LocalReplyDraft.current
    when (parse) {
        is ReplyParse.Valid -> ReplyChipRow(parse.options, onReply)
        is ReplyParse.Invalid -> Unit
    }
}

@Composable
private fun ReplyChipRow(
    options: List<String>,
    onReply: ((String) -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val chipColors =
        SuggestionChipDefaults.suggestionChipColors(
            containerColor = colors.secondaryContainer,
            labelColor = colors.onSecondaryContainer,
            disabledContainerColor = colors.surfaceContainerHighest,
            disabledLabelColor = colors.onSurfaceVariant,
        )
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        // Each chip's 48dp touch target already pads its 32dp body by 8dp, which is the row gap.
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        options.forEach { option ->
            val description = stringResource(R.string.suggested_reply_description, option)
            SuggestionChip(
                onClick = { onReply?.invoke(option) },
                enabled = onReply != null,
                label = { Text(option, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                shape = CircleShape,
                colors = chipColors,
                border = null,
                modifier = Modifier.semantics { contentDescription = description },
            )
        }
    }
}

private val previewReplies =
    GenUiValue.Component(
        "SuggestedReplies",
        mapOf(
            "options" to
                GenUiValue.Arr(
                    listOf(
                        GenUiValue.Str("Show the diff"),
                        GenUiValue.Str("Update the docs and the changelog"),
                        GenUiValue.Str("Summarize this file and list the functions it exports"),
                    ),
                ),
        ),
    )

@Preview(widthDp = 360)
@Composable
internal fun ReplyChipsPreview() {
    MaterialExpressiveTheme {
        CompositionLocalProvider(LocalReplyDraft provides {}) {
            ReplyChips(previewReplies)
        }
    }
}

@Preview(widthDp = 360)
@Composable
internal fun ReplyChipsDisabledPreview() {
    MaterialExpressiveTheme {
        ReplyChips(previewReplies)
    }
}
