package com.tamimarafat.ferngeist.feature.chat.markdown

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.SubcomposeMeasureScope
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.adamglin.compose.markdown.core.model.TableAlignment
import com.tamimarafat.ferngeist.feature.chat.chart.TableBars
import kotlin.math.roundToInt

// Vendored: SubcomposeLayout measure/place arithmetic, kept close to upstream so it stays diffable.

/**
 * Lays a table out at the width it needs, which may be wider than [availableWidth]: the caller's
 * scroll container carries the overflow, so its constraints are unbounded and the width to fit has
 * to come in as a parameter.
 *
 * A table that fits fills [availableWidth] exactly, as it always has. [minColumnWidth] is the floor
 * a column may be squeezed to; when the columns cannot hold it, the table overflows instead.
 *
 * [bars] adds a [bar] beside each number of one column, stretched to its share of the space there.
 * Columns then shrink further before the table overflows.
 */
@Composable
internal fun TableLayout(
    columnCount: Int,
    rowCount: Int,
    alignments: List<TableAlignment>,
    availableWidth: Dp,
    minColumnWidth: Dp,
    divider: @Composable () -> Unit,
    bar: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    bars: TableBars? = null,
    columnSpacing: Dp = 8.dp,
    rowSpacing: Dp = 6.dp,
    cell: @Composable (rowIndex: Int, columnIndex: Int, alignment: TableAlignment) -> Unit,
) {
    SubcomposeLayout(modifier) { constraints ->
        val columnSpacingPx = columnSpacing.roundToPx()
        val rowSpacingPx = rowSpacing.roundToPx()
        val totalColumnSpacing = columnSpacingPx * (columnCount - 1).coerceAtLeast(0)
        val resolvedAlignments =
            Array(columnCount) { columnIndex ->
                alignments.getOrElse(columnIndex) { TableAlignment.Default }
            }
        val preferredCells = measurePreferredCells(rowCount, columnCount, resolvedAlignments, cell)
        val preferredWidths = IntArray(columnCount) { columnIndex -> maxWidthOfColumn(preferredCells, columnIndex) }
        val metrics =
            if (bars == null) {
                tableMetrics(preferredWidths, availableWidth, minColumnWidth, totalColumnSpacing)
            } else {
                barredMetrics(bars, preferredWidths, availableWidth, minColumnWidth, totalColumnSpacing)
            }
        val cells =
            measureTableCells(preferredCells, resolvedAlignments, cell) { rowIndex, columnIndex ->
                // Only the header may use the room its column keeps for bars.
                if (rowIndex > 0 &&
                    columnIndex == bars?.column
                ) {
                    metrics.numberWidth
                } else {
                    metrics.columnWidths[columnIndex]
                }
            }
        val layoutWidth = metrics.tableWidth.coerceIn(constraints.minWidth, constraints.maxWidth)
        val headerDivider = measureHeaderDivider(rowCount, divider, layoutWidth)
        val table =
            MeasuredTable(
                cells = cells,
                columnWidths = metrics.columnWidths,
                alignments = resolvedAlignments,
                headerDivider = headerDivider,
                bars = bars?.let { measureBars(it, metrics, bar) },
                spacing = TableSpacing(column = columnSpacingPx, row = rowSpacingPx),
            )
        val layoutHeight = tableHeight(table)
        layout(
            width = layoutWidth,
            height = layoutHeight.coerceIn(constraints.minHeight, constraints.maxHeight),
        ) {
            placeTable(table, barGap.roundToPx())
        }
    }
}

/** A table measured for one pass: every cell at its final column width, ready to place. */
private class MeasuredTable(
    val cells: Array<Array<Placeable>>,
    val columnWidths: IntArray,
    val alignments: Array<TableAlignment>,
    val headerDivider: Placeable?,
    val bars: MeasuredBars?,
    val spacing: TableSpacing,
) {
    val rowHeights = IntArray(cells.size) { rowIndex -> maxHeightOfRow(cells, rowIndex) }
}

/** One column's bars by table row, drawn after a number that ends at [numberWidth]. */
private class MeasuredBars(
    val column: Int,
    val numberWidth: Int,
    val byRow: Map<Int, Placeable>,
)

/** Column widths plus the table's own width, which can exceed the space available for it. */
private class TableMetrics(
    val columnWidths: IntArray,
    val tableWidth: Int,
    /** How much of a bar column its numbers may use; its bars start after them. */
    val numberWidth: Int = 0,
)

/**
 * Fits the table to [availableWidth], or overflows it when the columns would be squeezed below
 * [minColumnWidth]. An unbounded parent offers no width to fit, so the table hugs its content
 * instead.
 */
private fun Density.tableMetrics(
    preferredWidths: IntArray,
    availableWidth: Dp,
    minColumnWidth: Dp,
    totalColumnSpacing: Int,
): TableMetrics {
    val minColumnWidthPx = minColumnWidth.roundToPx()
    if (!availableWidth.value.isFinite()) {
        val columnWidths =
            distributeTableColumnWidths(preferredWidths, preferredWidths.sum(), minColumnWidthPx)
        return TableMetrics(columnWidths, columnWidths.sum() + totalColumnSpacing)
    }
    val availablePx = availableWidth.roundToPx()
    val columnWidths =
        distributeTableColumnWidths(
            preferredWidths = preferredWidths,
            availableWidth = (availablePx - totalColumnSpacing).coerceAtLeast(0),
            minColumnWidth = minColumnWidthPx,
        )
    return TableMetrics(columnWidths, maxOf(availablePx, columnWidths.sum() + totalColumnSpacing))
}

/** The widths the table takes without bars, plus room for a [bars] column's bars after its numbers. */
private fun Density.barredMetrics(
    bars: TableBars,
    preferredWidths: IntArray,
    availableWidth: Dp,
    minColumnWidth: Dp,
    totalColumnSpacing: Int,
): TableMetrics {
    val floor = minColumnWidth * BARRED_COLUMN_SHARE
    val numbers = tableMetrics(preferredWidths, availableWidth - barRoom, floor, totalColumnSpacing)
    val widths = numbers.columnWidths.copyOf().also { it[bars.column] += barRoom.roundToPx() }
    val numberWidth = minOf(preferredWidths[bars.column], numbers.columnWidths[bars.column])
    return TableMetrics(widths, numbers.tableWidth + barRoom.roundToPx(), numberWidth)
}

private fun SubcomposeMeasureScope.measureBars(
    bars: TableBars,
    metrics: TableMetrics,
    bar: @Composable () -> Unit,
): MeasuredBars {
    val columnWidth = metrics.columnWidths[bars.column]
    val longest = columnWidth - metrics.numberWidth - barGap.roundToPx()
    val byRow =
        bars.fractions.entries.associate { (bodyRow, fraction) ->
            // The header is the table's first row.
            val row = bodyRow + 1
            val width = (longest * fraction).roundToInt().coerceAtLeast(1)
            row to subcompose("bar_$row", bar).first().measure(Constraints.fixed(width, barHeight.roundToPx()))
        }
    return MeasuredBars(bars.column, metrics.numberWidth, byRow)
}

private val barGap = 8.dp

/** The least a bar column adds to its numbers: the gap and the longest bar. */
private val barRoom = barGap + 64.dp
private val barHeight = 10.dp

/** How far a column may shrink below its usual floor to make room for bars. */
private const val BARRED_COLUMN_SHARE = 0.7f

/** Gaps between columns and between rows, in pixels. */
private class TableSpacing(
    val column: Int,
    val row: Int,
)

/** Each cell at its preferred size, measured unconstrained, so the column widths can be worked out. */
private fun SubcomposeMeasureScope.measurePreferredCells(
    rowCount: Int,
    columnCount: Int,
    alignments: Array<TableAlignment>,
    cell: @Composable (rowIndex: Int, columnIndex: Int, alignment: TableAlignment) -> Unit,
): Array<Array<Placeable>> =
    Array(rowCount) { rowIndex ->
        Array(columnCount) { columnIndex ->
            subcompose("pref_${rowIndex}_$columnIndex") {
                cell(rowIndex, columnIndex, alignments[columnIndex])
            }.first().measure(Constraints())
        }
    }

/** Cells that already fit their column keep their preferred measurement; the rest are re-measured to the column. */
private fun SubcomposeMeasureScope.measureTableCells(
    preferredCells: Array<Array<Placeable>>,
    alignments: Array<TableAlignment>,
    cell: @Composable (rowIndex: Int, columnIndex: Int, alignment: TableAlignment) -> Unit,
    widthOf: (rowIndex: Int, columnIndex: Int) -> Int,
): Array<Array<Placeable>> =
    Array(preferredCells.size) { rowIndex ->
        Array(alignments.size) { columnIndex ->
            val preferred = preferredCells[rowIndex][columnIndex]
            val width = widthOf(rowIndex, columnIndex)
            if (preferred.width <= width) {
                preferred
            } else {
                subcompose("cell_${rowIndex}_$columnIndex") {
                    cell(rowIndex, columnIndex, alignments[columnIndex])
                }.first().measure(Constraints(maxWidth = width))
            }
        }
    }

// Match previous library visuals: a single rule under the header row.
private fun SubcomposeMeasureScope.measureHeaderDivider(
    rowCount: Int,
    divider: @Composable () -> Unit,
    layoutWidth: Int,
): Placeable? =
    if (rowCount > 0) {
        subcompose("divider_header") {
            divider()
        }.first().measure(Constraints.fixedWidth(layoutWidth))
    } else {
        null
    }

private fun maxWidthOfColumn(
    cells: Array<Array<Placeable>>,
    columnIndex: Int,
): Int = cells.fold(0) { widest, row -> maxOf(widest, row[columnIndex].width) }

private fun maxHeightOfRow(
    cells: Array<Array<Placeable>>,
    rowIndex: Int,
): Int = cells[rowIndex].fold(0) { tallest, placeable -> maxOf(tallest, placeable.height) }

/** Rows and the spacing between them, with the header rule counted in after the first row. */
private fun tableHeight(table: MeasuredTable): Int {
    var layoutHeight = 0
    for (rowIndex in table.rowHeights.indices) {
        layoutHeight += table.rowHeights[rowIndex]
        if (rowIndex == 0 && table.headerDivider != null) {
            layoutHeight += table.spacing.row + table.headerDivider.height
        }
        if (rowIndex != table.rowHeights.size - 1) {
            layoutHeight += table.spacing.row
        }
    }
    return layoutHeight
}

private fun Placeable.PlacementScope.placeTable(
    table: MeasuredTable,
    barGapPx: Int,
) {
    val columnOffsets = IntArray(table.columnWidths.size)
    var x = 0
    for (columnIndex in columnOffsets.indices) {
        columnOffsets[columnIndex] = x
        x += table.columnWidths[columnIndex] + table.spacing.column
    }

    var y = 0
    for (rowIndex in table.rowHeights.indices) {
        for (columnIndex in table.columnWidths.indices) {
            val placeable = table.cells[rowIndex][columnIndex]
            val bars = table.bars?.takeIf { it.column == columnIndex }
            placeable.placeRelative(
                x =
                    columnOffsets[columnIndex] +
                        tableCellHorizontalOffset(
                            alignment = if (bars == null) table.alignments[columnIndex] else TableAlignment.Right,
                            columnWidth = bars?.numberWidth ?: table.columnWidths[columnIndex],
                            childWidth = placeable.width,
                        ),
                y = y,
            )
            bars?.byRow?.get(rowIndex)?.let { bar ->
                bar.placeRelative(
                    x = columnOffsets[columnIndex] + bars.numberWidth + barGapPx,
                    y = y + (placeable.height - bar.height) / 2,
                )
            }
        }
        y += table.rowHeights[rowIndex]
        if (rowIndex == 0 && table.headerDivider != null) {
            y += table.spacing.row
            table.headerDivider.placeRelative(0, y)
            y += table.headerDivider.height
        }
        if (rowIndex != table.rowHeights.size - 1) {
            y += table.spacing.row
        }
    }
}

/**
 * Column widths for [availableWidth]: content widths when they fit, otherwise every column down
 * to [minColumnWidth], widest first.
 *
 * The result sums to more than [availableWidth] only when holding that floor would not fit; the
 * caller scrolls that overflow.
 */
internal fun distributeTableColumnWidths(
    preferredWidths: IntArray,
    availableWidth: Int,
    minColumnWidth: Int,
): IntArray {
    val totalPreferred = preferredWidths.sum()
    return when {
        preferredWidths.isEmpty() -> {
            IntArray(0)
        }

        availableWidth <= 0 -> {
            IntArray(preferredWidths.size)
        }

        totalPreferred == 0 -> {
            evenWidths(preferredWidths.size, availableWidth)
        }

        totalPreferred <= availableWidth -> {
            preferredWidths.copyOf().also { it[it.lastIndex] += availableWidth - totalPreferred }
        }

        else -> {
            cappedToReadableWidth(preferredWidths, availableWidth, minColumnWidth)
        }
    }
}

/** Splits [availableWidth] evenly, the remainder going to the last column. */
private fun evenWidths(
    count: Int,
    availableWidth: Int,
): IntArray {
    val base = availableWidth / count
    val widths = IntArray(count) { base }
    widths[widths.lastIndex] += availableWidth - base * count
    return widths
}

/**
 * Holds every column to its content width, or to the larger of an even share and [minColumnWidth];
 * a table that cannot fit that floor overflows. Whatever the caps leave unspent goes back to the
 * capped columns, widest first, so a table that can fit fills the width instead of leaving a gap.
 */
private fun cappedToReadableWidth(
    preferredWidths: IntArray,
    availableWidth: Int,
    minColumnWidth: Int,
): IntArray {
    val cap = maxOf(availableWidth / preferredWidths.size, minColumnWidth)
    val widths = IntArray(preferredWidths.size) { index -> minOf(preferredWidths[index], cap) }
    spreadLeftover(widths, preferredWidths, availableWidth, availableWidth - widths.sum())
    return widths
}

/** Hands the leftover pixels one at a time to the columns the cap held back, widest first. */
private fun spreadLeftover(
    widths: IntArray,
    preferredWidths: IntArray,
    availableWidth: Int,
    leftover: Int,
) {
    if (leftover <= 0) return
    val expandable =
        preferredWidths.indices
            .filter { widths[it] < preferredWidths[it] }
            .sortedByDescending { preferredWidths[it] }
    var remaining = leftover
    var cursor = 0
    while (remaining > 0 && expandable.isNotEmpty()) {
        val index = expandable[cursor % expandable.size]
        if (widths[index] < preferredWidths[index]) {
            widths[index]++
            remaining--
        }
        cursor++
        if (cursor > expandable.size * (availableWidth + 1)) break
    }
    if (remaining > 0) {
        widths[widths.lastIndex] += remaining
    }
}
