package com.tamimarafat.ferngeist.feature.chat.genui.replies

import android.util.Log
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.core.common.ui.handCursor
import com.tamimarafat.ferngeist.core.common.ui.motion.rememberPressShape
import com.tamimarafat.ferngeist.feature.chat.R
import com.tamimarafat.ferngeist.feature.chat.ui.userBubbleShape

private const val REPLIES_LOG_TAG = "FerngeistReplies"

// The outline is quieter than the label it holds.
private const val OUTLINE_ALPHA = 0.5f

/**
 * Draws the body of a `replies` fence as chips that fill the composer's draft. A tap never sends:
 * the user edits and sends with the normal button. An empty or over-limit list draws nothing: the
 * reply's text already stands on its own.
 *
 * Bubbles in the user's own shape and on their side of the transcript, since the options are the
 * user's next words; an outline instead of the fill says they are not sent.
 */
@Composable
internal fun ReplyChips(
    source: String,
    onReply: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val parse = remember(source) { parseReplies(source) }
    SideEffect(parse) { Log.i(REPLIES_LOG_TAG, parse.logOutcome) }
    when (parse) {
        is ReplyParse.Valid -> ReplyChipRow(parse.options, onReply, modifier)
        is ReplyParse.Invalid -> Unit
    }
}

@Composable
private fun ReplyChipRow(
    options: List<String>,
    onReply: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // The prose around it is selectable; a long press here would select a label instead.
    DisableSelection {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.End,
        ) {
            // The minimum size would pad one-line pills only, so gaps would differ beside a wrapped
            // one. Touches still reach 48dp: Compose extends a small target into the gap.
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                options.forEach { option -> ReplyChip(option, onClick = { onReply(option) }) }
            }
        }
    }
}

@Composable
private fun ReplyChip(
    option: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(R.string.suggested_reply_description, option)
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        shape = rememberPressShape(userBubbleShape, interactionSource),
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.primary,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = OUTLINE_ALPHA)),
        interactionSource = interactionSource,
        modifier =
            modifier
                .widthIn(max = 420.dp)
                .handCursor()
                .semantics {
                    role = Role.Button
                    contentDescription = description
                },
    ) {
        Row(
            modifier = Modifier.heightIn(min = 40.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(R.drawable.ic_suggested_reply),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = option,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private const val PREVIEW_REPLIES = """
- Show the diff
- Run the tests
- Update the docs and the changelog
- Summarize this file, then list every function it exports
"""

@Preview(widthDp = 360)
@Composable
internal fun ReplyChipsPreview() {
    MaterialExpressiveTheme {
        ReplyChips(PREVIEW_REPLIES, onReply = {})
    }
}

@Preview(widthDp = 360)
@Composable
internal fun ReplyChipsDarkPreview() {
    MaterialExpressiveTheme(colorScheme = darkColorScheme()) {
        Surface { ReplyChips(PREVIEW_REPLIES, onReply = {}) }
    }
}
