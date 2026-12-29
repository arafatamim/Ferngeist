package com.tamimarafat.ferngeist.feature.chat.genui.replies

import android.util.Log
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.core.common.ui.handCursor
import com.tamimarafat.ferngeist.core.common.ui.motion.rememberPressShape
import com.tamimarafat.ferngeist.core.common.ui.onSecondaryClick
import com.tamimarafat.ferngeist.feature.chat.R
import com.tamimarafat.ferngeist.feature.chat.ui.flight.PromptFlights
import com.tamimarafat.ferngeist.feature.chat.ui.flight.PromptSource
import com.tamimarafat.ferngeist.feature.chat.ui.userBubbleShape
import kotlin.math.ceil

private const val REPLIES_LOG_TAG = "FerngeistReplies"

// The outline is quieter than the label it holds.
private const val OUTLINE_ALPHA = 0.5f
private const val LABEL_MAX_LINES = 2

/**
 * Draws the body of a `replies` fence as chips. A tap sends the option at once; a long press puts
 * it in the composer's draft to edit first. An empty or over-limit list draws nothing: the reply's
 * text already stands on its own.
 *
 * Bubbles in the user's own shape and on their side of the transcript, since the options are the
 * user's next words; an outline instead of the fill says they are not sent.
 */
@Composable
internal fun ReplyChips(
    source: String,
    onSend: (String) -> Unit,
    onDraft: (String) -> Unit,
    modifier: Modifier = Modifier,
    flights: PromptFlights? = null,
) {
    val parse = remember(source) { parseReplies(source) }
    SideEffect(parse) { Log.i(REPLIES_LOG_TAG, parse.logOutcome) }
    when (parse) {
        is ReplyParse.Valid -> ReplyChipRow(parse.options, onSend, onDraft, modifier, flights)
        is ReplyParse.Invalid -> Unit
    }
}

@Composable
private fun ReplyChipRow(
    options: List<String>,
    onSend: (String) -> Unit,
    onDraft: (String) -> Unit,
    modifier: Modifier = Modifier,
    flights: PromptFlights? = null,
) {
    // The prose around it is selectable; a long press here would select a label instead.
    DisableSelection {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.End,
        ) {
            options.forEach { option ->
                ReplyChip(option, onSend = { onSend(option) }, onDraft = { onDraft(option) }, flights = flights)
            }
        }
    }
}

@Composable
private fun ReplyChip(
    option: String,
    onSend: () -> Unit,
    onDraft: () -> Unit,
    modifier: Modifier = Modifier,
    flights: PromptFlights? = null,
) {
    val description = stringResource(R.string.suggested_reply_description, option)
    val draftLabel = stringResource(R.string.suggested_reply_draft)
    val interactionSource = remember { MutableInteractionSource() }
    val shape = rememberPressShape(userBubbleShape, interactionSource)
    val source = remember { PromptSource() }
    Surface(
        shape = shape,
        color = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.primary,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = OUTLINE_ALPHA)),
        // Not Surface(onClick): it has no long press.
        modifier =
            modifier
                .onPlaced { source.box = it }
                // Its bubble is on the way: the chip would be a second copy left behind.
                .drawWithContent { if (flights?.hides(source) != true) drawContent() }
                .widthIn(max = 420.dp)
                .clip(shape)
                .handCursor()
                .onSecondaryClick(onClick = onDraft)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = ripple(),
                    role = Role.Button,
                    onLongClickLabel = draftLabel,
                    onLongClick = onDraft,
                    onClick = {
                        flights?.stage(source)
                        onSend()
                    },
                ).semantics { contentDescription = description },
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
            ReplyLabel(option, source)
        }
    }
}

@Composable
private fun ReplyLabel(
    option: String,
    source: PromptSource,
) {
    val style = MaterialTheme.typography.labelLarge
    val measurer = rememberTextMeasurer()
    Text(
        text = option,
        style = style,
        maxLines = LABEL_MAX_LINES,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { source.layout = it },
        modifier =
            Modifier.onPlaced { source.text = it }.hugLines { maxWidth ->
                measurer.measure(
                    option,
                    style,
                    overflow = TextOverflow.Ellipsis,
                    maxLines = LABEL_MAX_LINES,
                    constraints = Constraints(maxWidth = maxWidth),
                )
            },
    )
}

/** A wrapped Text claims all the width it is offered; this narrows it to its longest line. */
private fun Modifier.hugLines(measureLines: (maxWidth: Int) -> TextLayoutResult) =
    layout { measurable, constraints ->
        val lines = measureLines(constraints.maxWidth)
        val longest = (0 until lines.lineCount).maxOf { lines.getLineRight(it) - lines.getLineLeft(it) }
        val width = ceil(longest).toInt().coerceIn(constraints.minWidth, constraints.maxWidth)
        val placeable = measurable.measure(constraints.copy(maxWidth = width))
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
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
        ReplyChips(PREVIEW_REPLIES, onSend = {}, onDraft = {})
    }
}

@Preview(widthDp = 360)
@Composable
internal fun ReplyChipsDarkPreview() {
    MaterialExpressiveTheme(colorScheme = darkColorScheme()) {
        Surface { ReplyChips(PREVIEW_REPLIES, onSend = {}, onDraft = {}) }
    }
}
