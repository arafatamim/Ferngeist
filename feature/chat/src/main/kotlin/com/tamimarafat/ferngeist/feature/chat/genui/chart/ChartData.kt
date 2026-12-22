package com.tamimarafat.ferngeist.feature.chat.genui.chart

import com.openui.annotations.OpenUIName
import com.openui.lang.OpenUIArray
import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue

// Provisional limits from the design's Stage 0; changed only with evidence from agent runs.
internal const val MAX_CHART_SERIES = 4
internal const val MAX_CHART_POINTS = 24

/** `line` and `bar` are the wire values the hint taught; the Kotlin names follow convention. */
internal enum class ChartKind {
    @OpenUIName("line")
    LINE,

    @OpenUIName("bar")
    BAR,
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
)

/** Why a `Chart` draws nothing. The catalogue sees arrays; the nested shape is checked here. */
internal enum class ChartFailure {
    TOO_MANY_SERIES,
    TOO_MANY_POINTS,
    NON_FINITE_VALUE,
    EMPTY_SERIES,
    MALFORMED,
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
            is ChartParse.Invalid -> "chart_invalid: ${failure.name.lowercase()}"
        }

/**
 * Applies the shape and limits a catalogue cannot express to the raw arrays the interpreter passed.
 * One malformed item rejects the whole chart: drawing the rest would show a chart that is subtly wrong.
 */
internal fun parseChart(
    kind: ChartKind,
    title: String,
    series: List<OpenUIValue>,
    unit: String?,
): ChartParse {
    val decoded = series.map(::decodeSeries)
    val kept = decoded.filterNotNull()
    val failure =
        when {
            series.isEmpty() -> ChartFailure.EMPTY_SERIES
            series.size > MAX_CHART_SERIES -> ChartFailure.TOO_MANY_SERIES
            decoded.any { it == null } -> ChartFailure.MALFORMED
            kept.any { it.points.isEmpty() } -> ChartFailure.EMPTY_SERIES
            kept.any { it.points.size > MAX_CHART_POINTS } -> ChartFailure.TOO_MANY_POINTS
            kept.any { line -> line.points.any { !it.value.isFinite() } } -> ChartFailure.NON_FINITE_VALUE
            else -> null
        }
    return failure?.let(ChartParse::Invalid) ?: ChartParse.Valid(ChartData(kind, title, kept, unit))
}

/** One series, or null for a fence that streamed a non-object, a missing name or non-array points. */
private fun decodeSeries(value: OpenUIValue): ChartSeries? {
    val obj = value as? OpenUIObject
    val name = (obj?.get("name") as? OpenUIValue.Str)?.value?.takeIf { it.isNotBlank() }
    val points = (obj?.get("points") as? OpenUIArray)?.items?.map(::decodePoint)
    if (name == null || points == null || points.any { it == null }) return null
    return ChartSeries(name, points.filterNotNull())
}

/** One point, or null when the label is missing or blank, or the value is not a number. */
private fun decodePoint(value: OpenUIValue): ChartPoint? {
    val obj = value as? OpenUIObject ?: return null
    val label = (obj["label"] as? OpenUIValue.Str)?.value?.takeIf { it.isNotBlank() } ?: return null
    val number = (obj["value"] as? OpenUIValue.Num)?.value ?: return null
    return ChartPoint(label, number)
}
