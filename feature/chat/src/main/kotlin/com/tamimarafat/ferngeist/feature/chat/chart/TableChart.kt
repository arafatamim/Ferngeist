package com.tamimarafat.ferngeist.feature.chat.chart

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.adamglin.compose.markdown.core.model.BlockNode
import com.tamimarafat.ferngeist.feature.chat.markdown.toAnnotatedString
import kotlin.math.abs

internal enum class ChartKind { LINE, BAR }

/** What a `chart` fence asked for. A null [kind] leaves the choice to the reader. */
internal data class ChartRequest(
    val kind: ChartKind? = null,
)

/**
 * One plotted column, at [column] in its table. [values] and [texts] line up with [ChartData.labels];
 * a missing cell is null.
 */
internal data class Measure(
    val column: Int,
    val name: String,
    val unit: String?,
    val values: List<Double?>,
    val texts: List<String>,
)

internal val Measure.title: String
    get() = if (unit == null) name else "$name ($unit)"

/** A measure on show, in the colour it keeps while others come and go. */
@Immutable
internal data class ColoredMeasure(
    val measure: Measure,
    val color: Color,
)

/**
 * [rows] are the table's body rows the chart plots. [shared] is whether the measures can be read on one
 * axis; otherwise they are shown one at a time.
 */
internal data class ChartData(
    val kind: ChartKind,
    val rows: List<Int>,
    val labels: List<String>,
    val measures: List<Measure>,
    val shared: Boolean,
)

/** Bars for one table column: how much of the longest bar each body row fills. */
internal data class TableBars(
    val column: Int,
    val fractions: Map<Int, Float>,
)

/** The bars to draw inside the table itself, or null when this chart belongs below it. */
internal fun ChartData.tableBars(): TableBars? {
    val measure = measures.singleOrNull()?.takeIf { kind == ChartKind.BAR } ?: return null
    val peak = measure.values.maxOf { it ?: 0.0 }
    val filled = rows.zip(measure.values).mapNotNull { (row, value) -> value?.takeIf { it > 0 }?.let { row to it } }
    return TableBars(measure.column, filled.associate { (row, value) -> row to (value / peak).toFloat() })
}

/**
 * The chart of [this] table, or null to leave it as a table. A table without a [request] is held to
 * stricter limits, because nobody asked for its chart and the reader cannot hide it.
 */
internal fun BlockNode.TableBlock.readChart(request: ChartRequest? = null): ChartData? {
    val columns = readColumns()
    val label = columns.firstOrNull { !it.isNumeric } ?: columns.firstOrNull() ?: return null
    val rows = label.texts.indices.filterNot { isTotal(label.texts[it]) }
    val labels = rows.map(label.texts::get)
    if (labels.any(String::isBlank) || labels.distinct().size != labels.size) return null

    val kind = chooseKind(labels, request)
    val measures =
        columns
            .filter { it !== label }
            .mapNotNull { it.toMeasure(rows) }
            .filter { it.isDrawable(kind, asked = request != null) }
    // Bars for a single measure go inside the table and add no height, so its length does not matter.
    val inTable = kind == ChartKind.BAR && measures.size == 1
    val fits = inTable || rows.size in rowsBelow(kind, asked = request != null)
    return if (fits && measures.isNotEmpty()) {
        ChartData(kind, rows, labels, measures, areComparable(measures))
    } else {
        null
    }
}

private class Column(
    val index: Int,
    val header: String,
    val texts: List<String>,
) {
    val cells = texts.map(::readCell)
    val isNumeric = cells.none { it is Cell.Unreadable } && cells.any { it is Cell.Number }

    /** Row numbers and identifiers: numbers that name a row and measure nothing. */
    val isIndex: Boolean
        get() =
            header.lowercase().trimEnd('.') in indexHeaders ||
                (header.isBlank() && isNumeric && labelSpacing(texts) == LabelSpacing.EVEN)

    fun toMeasure(rows: List<Int>): Measure? {
        val kept = rows.map(cells::get)
        val numbers = kept.filterIsInstance<Cell.Number>()
        val (name, headerUnit) = splitHeader(header)
        val cellUnits = numbers.map { it.unit }.distinct()
        val agrees = cellUnits.size == 1 && (headerUnit == null || cellUnits.single() in setOf(null, headerUnit))
        if (kept.any { it is Cell.Unreadable } || numbers.size < MIN_VALUES || !agrees) return null
        return Measure(
            column = index,
            name = name,
            unit = headerUnit ?: cellUnits.single(),
            values = kept.map { (it as? Cell.Number)?.value },
            texts = rows.map(texts::get),
        )
    }
}

private fun BlockNode.TableBlock.readColumns(): List<Column> =
    header.cells.indices
        .map { index -> Column(index, header.text(index), rows.map { it.text(index) }) }
        .filterNot { it.isIndex }

private fun BlockNode.TableRow.text(index: Int): String =
    cells
        .getOrNull(index)
        ?.children
        ?.toAnnotatedString()
        ?.text
        ?.trim()
        .orEmpty()

/** `main (ms)` is `main` in ms. Only known units count, so `Size (before)` keeps its whole name. */
private fun splitHeader(header: String): Pair<String, String?> {
    val (name, unit) = headerUnit.matchEntire(header)?.destructured ?: return header to null
    return if (unit in knownUnits || '/' in unit) name to unit else header to null
}

private fun isTotal(label: String): Boolean = label.lowercase().trim { !it.isLetter() } in totalLabels

private fun chooseKind(
    labels: List<String>,
    request: ChartRequest?,
): ChartKind {
    val spacing = labelSpacing(labels)
    val line =
        when (request?.kind) {
            ChartKind.LINE -> spacing != LabelSpacing.UNEVEN
            ChartKind.BAR -> false
            null -> spacing == LabelSpacing.EVEN && labels.size >= MIN_ROWS_BELOW
        }
    return if (line) ChartKind.LINE else ChartKind.BAR
}

private fun Measure.isDrawable(
    kind: ChartKind,
    asked: Boolean,
): Boolean {
    val numbers = values.filterNotNull()
    // A line drawn across a missing value would invent one.
    val unbroken = values.dropWhile { it == null }.dropLastWhile { it == null }.none { it == null }
    val fitsKind = if (kind == ChartKind.LINE) unbroken else numbers.none { it < 0 }
    return fitsKind && (asked || showsShape(numbers))
}

/** Equal values draw nothing new, and counts below ten are quicker to read in the table. */
private fun Measure.showsShape(numbers: List<Double>): Boolean {
    val smallCounts = unit == null && numbers.all { it in 0.0..<SMALL_COUNT && it % 1 == 0.0 }
    return !smallCounts && numbers.distinct().size > 1
}

/** How many rows a chart drawn below its table may have, where every row adds height. */
private fun rowsBelow(
    kind: ChartKind,
    asked: Boolean,
): IntRange {
    val most =
        when {
            kind == ChartKind.LINE -> MAX_LINE_ROWS
            asked -> MAX_ASKED_BAR_ROWS
            else -> MAX_BAR_ROWS
        }
    return (if (asked) MIN_VALUES else MIN_ROWS_BELOW)..most
}

/** One unit, and no measure so small beside another that its bars would vanish. */
private fun areComparable(measures: List<Measure>): Boolean {
    val peaks = measures.map { measure -> measure.values.filterNotNull().maxOf(::abs) }
    return measures.size <= MAX_SHARED_MEASURES &&
        measures.distinctBy { it.unit }.size == 1 &&
        peaks.max() <= peaks.min() * MAX_PEAK_RATIO
}

// Provisional limits from docs/designs/table-charts.md; changed only with evidence from real tables.
private const val MIN_VALUES = 3
private const val MIN_ROWS_BELOW = 4
private const val MAX_BAR_ROWS = 12
private const val MAX_ASKED_BAR_ROWS = 30
private const val MAX_LINE_ROWS = 60
private const val MAX_SHARED_MEASURES = 4
private const val MAX_PEAK_RATIO = 10
private const val SMALL_COUNT = 10.0

private val indexHeaders = setOf("#", "no", "id", "line", "pr", "issue", "port")
private val totalLabels = setOf("total", "sum", "average", "avg", "mean", "overall")
private val headerUnit = Regex("""(.*\S)\s*\(([^()]+)\)""")
private val knownUnits =
    "% $ € £ ¥ ₹ ns µs μs us ms s sec min h d days B KB kB MB GB TB KiB MiB GiB bytes px dp fps Hz MHz GHz"
        .split(' ')
        .toSet()
