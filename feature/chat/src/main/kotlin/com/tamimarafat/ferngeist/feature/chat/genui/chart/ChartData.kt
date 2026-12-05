package com.tamimarafat.ferngeist.feature.chat.genui.chart

import com.tamimarafat.ferngeist.genui.GenUiValue

// Provisional limits from the design's Stage 0; changed only with evidence from agent runs.
internal const val MAX_CHART_SOURCE_BYTES = 4 * 1024
internal const val MAX_CHART_SERIES = 4
internal const val MAX_CHART_POINTS = 24

internal enum class ChartKind(
    val wireName: String,
) {
    LINE("line"),
    BAR("bar"),
}

internal data class ChartPoint(
    val label: String,
    val value: Double,
)

internal data class ChartSeries(
    val name: String,
    val points: List<ChartPoint>,
)

internal data class ChartData(
    val kind: ChartKind,
    val title: String,
    val series: List<ChartSeries>,
    val unit: String?,
) {
    /** The series a legend mask leaves visible; bit `i` belongs to series `i`. Empty hides the plot. */
    fun visibleSeries(mask: Int): List<ChartSeries> = series.filterIndexed { index, _ -> mask and (1 shl index) != 0 }
}

/** Every series on, before the reader toggles anything. */
internal val ChartData.initialMask: Int
    get() = (1 shl series.size) - 1

/** Why a `Chart` draws nothing. The catalogue checks the top-level props; these are what it cannot see. */
internal enum class ChartFailure(
    val reason: String,
) {
    SOURCE_TOO_LARGE("source-too-large"),
    TOO_MANY_SERIES("too-many-series"),
    TOO_MANY_POINTS("too-many-points"),
    NON_FINITE_VALUE("non-finite-value"),
    EMPTY_SERIES("empty-series"),

    /** A series or point that is not the `{ name, points }` / `{ label, value }` shape. */
    MALFORMED("malformed"),
}

internal sealed interface ChartParse {
    data class Valid(
        val chart: ChartData,
    ) : ChartParse

    data class Invalid(
        val failure: ChartFailure,
    ) : ChartParse
}

/** The line logged once per chart; the composable only writes it. */
internal val ChartParse.logOutcome: String
    get() =
        when (this) {
            is ChartParse.Valid -> "chart_ok"
            is ChartParse.Invalid ->
                if (failure == ChartFailure.SOURCE_TOO_LARGE) "chart_oversize" else "chart_invalid"
        }

/**
 * Turns a catalogue-validated `Chart` into [ChartData]. [source] is the whole fence: the byte cap
 * bounds what one reply can make the app lay out, whatever else the fence holds.
 */
internal fun parseChart(
    source: String,
    chart: GenUiValue.Component,
): ChartParse {
    // A UTF-8 string is never shorter in bytes than in chars, so a long fence is rejected unencoded.
    if (source.length > MAX_CHART_SOURCE_BYTES || source.encodeToByteArray().size > MAX_CHART_SOURCE_BYTES) {
        return ChartParse.Invalid(ChartFailure.SOURCE_TOO_LARGE)
    }
    val kind = ChartKind.entries.firstOrNull { it.wireName == chart.text("kind") }
    val title = chart.text("title")
    val series =
        chart.array("series")?.map {
            it.toSeries() ?: return ChartParse.Invalid(ChartFailure.MALFORMED)
        }
    if (kind == null || title == null || series == null) return ChartParse.Invalid(ChartFailure.MALFORMED)
    val failure =
        when {
            series.isEmpty() || series.any { it.points.isEmpty() } -> ChartFailure.EMPTY_SERIES
            series.size > MAX_CHART_SERIES -> ChartFailure.TOO_MANY_SERIES
            series.any { it.points.size > MAX_CHART_POINTS } -> ChartFailure.TOO_MANY_POINTS
            series.any { line -> line.points.any { !it.value.isFinite() } } -> ChartFailure.NON_FINITE_VALUE
            else -> null
        }
    return failure?.let(ChartParse::Invalid)
        ?: ChartParse.Valid(ChartData(kind, title, series, chart.text("unit")))
}

private fun GenUiValue.toSeries(): ChartSeries? {
    val entries = (this as? GenUiValue.Obj)?.entries
    val name = (entries?.get("name") as? GenUiValue.Str)?.value
    val points = (entries?.get("points") as? GenUiValue.Arr)?.items?.map { it.toPoint() ?: return null }
    return if (name == null || points == null) null else ChartSeries(name, points)
}

private fun GenUiValue.toPoint(): ChartPoint? {
    val entries = (this as? GenUiValue.Obj)?.entries
    val label = (entries?.get("label") as? GenUiValue.Str)?.value
    val value = (entries?.get("value") as? GenUiValue.Num)?.value
    return if (label == null || value == null) null else ChartPoint(label, value)
}
