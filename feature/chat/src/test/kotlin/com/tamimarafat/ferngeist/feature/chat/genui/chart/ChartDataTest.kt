package com.tamimarafat.ferngeist.feature.chat.genui.chart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The limits the catalogue cannot express, applied to the typed props the runtime already
 * validated. A failure here is either a fence past a limit the app would try to draw, or a valid
 * fence it would drop.
 */
class ChartDataTest {
    @Test
    fun parse_twoLineSeries_returnsSeriesInOrder() {
        val result =
            parse(
                kind = ChartKind.LINE,
                title = "Latency",
                series = listOf(series("p50", 12, 11), series("p95", 40, 38)),
                unit = "ms",
            )

        val expected =
            ChartData(
                kind = ChartKind.LINE,
                title = "Latency",
                series =
                    listOf(
                        ChartSeries("p50", listOf(ChartPoint("p0", 12.0), ChartPoint("p1", 11.0))),
                        ChartSeries("p95", listOf(ChartPoint("p0", 40.0), ChartPoint("p1", 38.0))),
                    ),
                unit = "ms",
            )
        assertEquals(ChartParse.Valid(expected), result)
    }

    @Test
    fun parse_barChartWithoutUnit_isValid() {
        val result =
            parse(
                kind = ChartKind.BAR,
                title = "Throughput",
                series = listOf(series("after", 1530, 1580)),
            ) as ChartParse.Valid

        assertEquals(ChartKind.BAR, result.chart.kind)
        assertNull(result.chart.unit)
    }

    @Test
    fun parse_chartAtEveryLimit_isValid() {
        val values = IntArray(MAX_CHART_POINTS) { it }
        val all = List(MAX_CHART_SERIES) { index -> series("s$index", *values) }

        assertTrue(parse(kind = ChartKind.BAR, title = "Edge", series = all) is ChartParse.Valid)
    }

    @Test
    fun parse_sourceOverByteLimit_failsAsSourceTooLarge() {
        // Multi-byte characters: the cap is bytes on the wire, not characters.
        val source = "é".repeat(MAX_CHART_SOURCE_BYTES / 2 + 1)

        assertInvalid(ChartFailure.SOURCE_TOO_LARGE, parse(source = source, series = listOf(series("a", 1, 2))))
    }

    @Test
    fun parse_moreSeriesThanLimit_failsAsTooManySeries() {
        val all = List(MAX_CHART_SERIES + 1) { index -> series("s$index", 1, 2) }

        assertInvalid(ChartFailure.TOO_MANY_SERIES, parse(series = all))
    }

    @Test
    fun parse_morePointsThanLimit_failsAsTooManyPoints() {
        val values = IntArray(MAX_CHART_POINTS + 1) { it }

        assertInvalid(ChartFailure.TOO_MANY_POINTS, parse(series = listOf(series("a", *values))))
    }

    @Test
    fun parse_nonFiniteValue_failsAsNonFiniteValue() {
        val series = ChartSeries("a", listOf(ChartPoint("x", Double.POSITIVE_INFINITY)))

        assertInvalid(ChartFailure.NON_FINITE_VALUE, parse(series = listOf(series)))
    }

    @Test
    fun parse_noSeriesOrSeriesWithoutPoints_failsAsEmptySeries() {
        assertInvalid(ChartFailure.EMPTY_SERIES, parse(series = emptyList()))
        assertInvalid(ChartFailure.EMPTY_SERIES, parse(series = listOf(ChartSeries("a", emptyList()))))
    }

    @Test
    fun parse_logOutcome_namesTheChartLogEvent() {
        assertEquals("chart_ok", parse(series = listOf(series("a", 1, 2))).logOutcome)
        assertEquals("chart_invalid", parse(series = emptyList()).logOutcome)
        assertEquals(
            "chart_oversize",
            parse(source = "é".repeat(MAX_CHART_SOURCE_BYTES / 2 + 1), series = listOf(series("a", 1, 2))).logOutcome,
        )
    }

    private fun assertInvalid(
        failure: ChartFailure,
        result: ChartParse,
    ) {
        assertEquals(ChartParse.Invalid(failure), result)
    }

    /** The same path the component takes: typed props in, the limit result out. */
    private fun parse(
        source: String = """root = Chart("line", "Latency", [])""",
        kind: ChartKind = ChartKind.LINE,
        title: String = "Latency",
        series: List<ChartSeries> = listOf(series("p50", 1, 2)),
        unit: String? = null,
    ): ChartParse = parseChart(source, kind, title, series, unit)

    /** One series whose point labels are `p0`, `p1`, ... */
    private fun series(
        name: String,
        vararg values: Int,
    ): ChartSeries =
        ChartSeries(
            name,
            values.mapIndexed { index, value -> ChartPoint("p$index", value.toDouble()) },
        )
}
