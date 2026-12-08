package com.tamimarafat.ferngeist.feature.chat.genui.chart

import com.openui.annotations.OpenUIName

// Provisional limits from the design's Stage 0; changed only with evidence from agent runs.
internal const val MAX_CHART_SOURCE_BYTES = 4 * 1024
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
) {
    /** The series a legend mask leaves visible; bit `i` belongs to series `i`. Empty hides the plot. */
    fun visibleSeries(mask: Int): List<ChartSeries> = series.filterIndexed { index, _ -> mask and (1 shl index) != 0 }
}

/** Every series on, before the reader toggles anything. */
internal val ChartData.initialMask: Int
    get() = (1 shl series.size) - 1

/** Why a `Chart` draws nothing. The runtime checks the prop types; these are what it cannot see. */
internal enum class ChartFailure {
    SOURCE_TOO_LARGE,
    TOO_MANY_SERIES,
    TOO_MANY_POINTS,
    NON_FINITE_VALUE,
    EMPTY_SERIES,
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
 * Applies the limits a catalogue cannot express to the typed props the runtime already validated.
 * [source] is the whole fence: the byte cap bounds what one reply can make the app lay out,
 * whatever else the fence holds.
 */
internal fun parseChart(
    source: String,
    kind: ChartKind,
    title: String,
    series: List<ChartSeries>,
    unit: String?,
): ChartParse {
    // A UTF-8 string is never shorter in bytes than in chars, so a long fence is rejected unencoded.
    if (source.length > MAX_CHART_SOURCE_BYTES || source.encodeToByteArray().size > MAX_CHART_SOURCE_BYTES) {
        return ChartParse.Invalid(ChartFailure.SOURCE_TOO_LARGE)
    }
    val failure =
        when {
            series.isEmpty() || series.any { it.points.isEmpty() } -> ChartFailure.EMPTY_SERIES
            series.size > MAX_CHART_SERIES -> ChartFailure.TOO_MANY_SERIES
            series.any { it.points.size > MAX_CHART_POINTS } -> ChartFailure.TOO_MANY_POINTS
            series.any { line -> line.points.any { !it.value.isFinite() } } -> ChartFailure.NON_FINITE_VALUE
            else -> null
        }
    return failure?.let(ChartParse::Invalid) ?: ChartParse.Valid(ChartData(kind, title, series, unit))
}
