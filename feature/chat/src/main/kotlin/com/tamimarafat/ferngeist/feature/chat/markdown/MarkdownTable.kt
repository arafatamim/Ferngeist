/*
 * Vendored from com.adamglin.compose.markdown:markdown-compose 0.1.5 (MIT, (c) 2026 Adam Glin).
 * Trimmed: links open through the platform handler (no click callback), and the column-width
 * entry point is folded into its one implementation. A table wider than the space it has scrolls
 * rather than squeezing its columns. See MarkdownBlocks.kt for why the vendor exists.
 */

package com.tamimarafat.ferngeist.feature.chat.markdown

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.adamglin.compose.markdown.core.model.BlockNode
import com.adamglin.compose.markdown.core.model.TableAlignment
import com.tamimarafat.ferngeist.core.common.ui.edgeFadeMask
import com.tamimarafat.ferngeist.feature.chat.chart.ChartBlock
import com.tamimarafat.ferngeist.feature.chat.chart.ChartRequest
import com.tamimarafat.ferngeist.feature.chat.chart.TableBars
import com.tamimarafat.ferngeist.feature.chat.chart.mayBecomeTable
import com.tamimarafat.ferngeist.feature.chat.chart.readChart
import com.tamimarafat.ferngeist.feature.chat.chart.readChartFence
import com.tamimarafat.ferngeist.feature.chat.chart.tableBars

@Composable
internal fun TableBlock(
    block: BlockNode.TableBlock,
    styles: MarkdownBlockStyles,
    modifier: Modifier = Modifier,
    bars: TableBars? = null,
) {
    val rows = remember(block) { listOf(block.header) + block.rows }
    val columnCount = block.header.cells.size
    if (columnCount == 0) return

    val headerStyle = MarkdownTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
    val bodyStyle = MarkdownTheme.typography.bodyMedium
    val borderColor = MarkdownTheme.colors.borderMuted
    val cellModels =
        remember(block, styles) {
            rows.map { row ->
                row.cells.map { cell ->
                    cell.children.toAnnotatedString(styles.inline)
                }
            }
        }

    // The border is part of the scrolling content, not a frame around it: a frame that stays put
    // reads as the whole table, while a border clipped at the bubble edge shows there is more.
    // The mask erases the edges instead of painting the bubble color over them, so it works on any
    // bubble surface. The scroll's child is measured unbounded, so the width to fit is handed to
    // TableLayout instead of being read off its constraints.
    val framePadding = 10.dp
    // Measured, not guessed: a fixed dp floor shrinks the line as the user's text grows, while the
    // monospaced advance keeps a character count the same measure at every font scale.
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val minColumnWidth =
        remember(bodyStyle, density, measurer) {
            with(density) {
                measurer
                    .measure("M".repeat(READABLE_COLUMNS), bodyStyle, maxLines = 1)
                    .size
                    .width
                    .toDp()
            }
        }
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val scrollState = rememberScrollState()
        TableLayout(
            columnCount = columnCount,
            rowCount = rows.size,
            alignments = block.alignments,
            availableWidth = (maxWidth - framePadding * 2).coerceAtLeast(0.dp),
            minColumnWidth = minColumnWidth,
            bars = bars,
            modifier =
                Modifier
                    .edgeFadeMask(scrollState = scrollState, orientation = Orientation.Horizontal)
                    .horizontalScroll(scrollState)
                    .border(
                        width = 1.dp,
                        color = borderColor.copy(alpha = 0.75f),
                        shape = RoundedCornerShape(10.dp),
                    ).padding(framePadding),
            divider = {
                MarkdownDivider(color = borderColor)
            },
            bar = { Box(Modifier.background(MaterialTheme.colorScheme.primary, RoundedCornerShape(3.dp))) },
        ) { rowIndex, columnIndex, alignment ->
            val model = cellModels[rowIndex][columnIndex]
            val baseStyle = if (rowIndex == 0) headerStyle else bodyStyle
            // Prefer content-sized measure: skip fillMaxWidth so preferred widths stay honest.
            MarkdownInlineText(
                text = model,
                style = baseStyle.copy(textAlign = alignment.toTextAlign()),
                fillMaxWidth = false,
            )
        }
    }
}

/**
 * The narrowest a column may be squeezed to, in characters of the table's body face. Below it a
 * cell breaks words into slivers, so the table keeps the width and scrolls instead — the floor is
 * what makes that decision about the content, not about how wide the container happens to be.
 */
private const val READABLE_COLUMNS = 20

internal fun tableCellHorizontalOffset(
    alignment: TableAlignment,
    columnWidth: Int,
    childWidth: Int,
): Int {
    val free = (columnWidth - childWidth).coerceAtLeast(0)
    return when (alignment) {
        TableAlignment.Center -> free / 2
        TableAlignment.Right -> free
        TableAlignment.Default, TableAlignment.Left -> 0
    }
}

private fun TableAlignment.toTextAlign(): TextAlign =
    when (this) {
        TableAlignment.Center -> TextAlign.Center
        TableAlignment.Right -> TextAlign.End
        TableAlignment.Default, TableAlignment.Left -> TextAlign.Start
    }

/**
 * A table and, once [complete], its numbers drawn as bars inside it or as a chart below it. [title]
 * and [request] come from a `chart` fence.
 */
@Composable
internal fun ChartedTable(
    table: BlockNode.TableBlock,
    styles: MarkdownBlockStyles,
    complete: Boolean,
    modifier: Modifier = Modifier,
    title: String? = null,
    request: ChartRequest? = null,
) {
    val chart = remember(table, complete, request) { if (complete) table.readChart(request) else null }
    val bars = remember(chart) { chart?.tableBars() }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (title != null) {
            BasicText(
                text = title,
                style = MarkdownTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            )
        }
        TableBlock(block = table, styles = styles, bars = bars)
        if (chart != null && bars == null) ChartBlock(chart)
    }
}

/** A `chart` fence draws as its table; one that holds anything else stays a code block. */
@Composable
internal fun ChartFenceBlock(
    block: BlockNode.FencedCodeBlock,
    styles: MarkdownBlockStyles,
    growing: Boolean,
    modifier: Modifier = Modifier,
    reveal: BlockReveal? = null,
) {
    val alpha = rememberAtomicRevealAlpha(reveal)
    val whole = modifier.graphicsLayer { this.alpha = alpha.value }
    val fence = remember(block) { block.readChartFence() }
    val open = growing && !block.isClosed
    if (fence != null) {
        ChartedTable(
            table = fence.table,
            styles = styles,
            complete = !open,
            modifier = whole,
            title = fence.title,
            request = fence.request,
        )
    } else if (!open || !block.mayBecomeTable) {
        CodeBlock(
            literal = block.literal,
            languageHint = block.languageHint,
            infoString = block.infoString,
            isClosed = block.isClosed,
            styles = styles,
            modifier = whole,
        )
    }
}
