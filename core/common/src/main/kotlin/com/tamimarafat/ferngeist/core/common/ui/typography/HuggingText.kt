package com.tamimarafat.ferngeist.core.common.ui.typography

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import kotlin.math.ceil

/**
 * Text that takes only the width its longest line needs. A wrapped [Text] claims all the width it
 * is offered, so a bubble holding one wide line and one short one would fill its container.
 */
@Composable
fun HuggingText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    val measurer = rememberTextMeasurer()
    Text(
        text = text,
        style = style,
        color = color,
        maxLines = maxLines,
        overflow = overflow,
        onTextLayout = onTextLayout,
        modifier =
            modifier.hugLines { maxWidth ->
                measurer.measure(
                    text,
                    style,
                    overflow = overflow,
                    maxLines = maxLines,
                    constraints = Constraints(maxWidth = maxWidth),
                )
            },
    )
}

private fun Modifier.hugLines(measureLines: (maxWidth: Int) -> TextLayoutResult) =
    layout { measurable, constraints ->
        val lines = measureLines(constraints.maxWidth)
        val longest = (0 until lines.lineCount).maxOf { lines.getLineRight(it) - lines.getLineLeft(it) }
        val width = ceil(longest).toInt().coerceIn(constraints.minWidth, constraints.maxWidth)
        val placeable = measurable.measure(constraints.copy(maxWidth = width))
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
