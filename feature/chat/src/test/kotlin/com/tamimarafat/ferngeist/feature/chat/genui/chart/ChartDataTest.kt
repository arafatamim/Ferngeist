package com.tamimarafat.ferngeist.feature.chat.genui.chart

import com.openui.lang.OpenUIArray
import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Applies the shape and limits the catalogue cannot express to the raw props the interpreter
 * passed. A failure here is either a fence past a limit the app would try to draw, or a malformed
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
        val series = rawSeries("a", listOf(point("x", Double.POSITIVE_INFINITY)))

        assertInvalid(ChartFailure.NON_FINITE_VALUE, parse(series = listOf(series)))
    }

    @Test
    fun parse_noSeriesOrSeriesWithoutPoints_failsAsEmptySeries() {
        assertInvalid(ChartFailure.EMPTY_SERIES, parse(series = emptyList()))
        assertInvalid(ChartFailure.EMPTY_SERIES, parse(series = listOf(rawSeries("a", emptyList()))))
    }

    @Test
    fun parse_stringValue_failsAsMalformed() {
        val point =
            OpenUIObject(
                listOf("label" to OpenUIValue.Str("p0"), "value" to OpenUIValue.Str("2")),
            )

        assertInvalid(ChartFailure.MALFORMED, parse(series = listOf(rawSeries("a", listOf(point)))))
    }

    @Test
    fun parse_pointWithoutLabel_failsAsMalformed() {
        val point = OpenUIObject(listOf("value" to OpenUIValue.Num(1.0)))

        assertInvalid(ChartFailure.MALFORMED, parse(series = listOf(rawSeries("a", listOf(point)))))
    }

    @Test
    fun parse_pointWithBlankLabel_failsAsMalformed() {
        val point =
            OpenUIObject(
                listOf("label" to OpenUIValue.Str(" "), "value" to OpenUIValue.Num(1.0)),
            )

        assertInvalid(ChartFailure.MALFORMED, parse(series = listOf(rawSeries("a", listOf(point)))))
    }

    @Test
    fun parse_nonObjectPoint_failsAsMalformed() {
        val point = OpenUIValue.Num(1.0)

        assertInvalid(ChartFailure.MALFORMED, parse(series = listOf(rawSeries("a", listOf(point)))))
    }

    @Test
    fun parse_nonObjectSeries_failsAsMalformed() {
        assertInvalid(ChartFailure.MALFORMED, parse(series = listOf(OpenUIValue.Num(1.0))))
    }

    @Test
    fun parse_seriesWithoutName_failsAsMalformed() {
        val series =
            OpenUIObject(
                listOf("points" to OpenUIArray(listOf(point("p0", 1.0)))),
            )

        assertInvalid(ChartFailure.MALFORMED, parse(series = listOf(series)))
    }

    @Test
    fun parse_pointsNotAnArray_failsAsMalformed() {
        val series =
            OpenUIObject(
                listOf("name" to OpenUIValue.Str("a"), "points" to OpenUIValue.Str("none")),
            )

        assertInvalid(ChartFailure.MALFORMED, parse(series = listOf(series)))
    }

    @Test
    fun parse_logOutcome_namesTheChartLogEvent() {
        assertEquals("chart_ok", parse(series = listOf(series("a", 1, 2))).logOutcome)
        assertEquals("chart_invalid: empty_series", parse(series = emptyList()).logOutcome)
    }

    private fun assertInvalid(
        failure: ChartFailure,
        result: ChartParse,
    ) {
        assertEquals(ChartParse.Invalid(failure), result)
    }

    /** The same path the component takes: raw props in, the limit result out. */
    private fun parse(
        kind: ChartKind = ChartKind.LINE,
        title: String = "Latency",
        series: List<OpenUIValue> = listOf(series("p50", 1, 2)),
        unit: String? = null,
    ): ChartParse = parseChart(kind, title, series, unit)

    /** One series whose point labels are `p0`, `p1`, ... */
    private fun series(
        name: String,
        vararg values: Int,
    ): OpenUIValue =
        rawSeries(
            name,
            values.mapIndexed { index, value -> point("p$index", value.toDouble()) },
        )

    private fun rawSeries(
        name: String,
        points: List<OpenUIValue>,
    ): OpenUIValue =
        OpenUIObject(
            listOf(
                "name" to OpenUIValue.Str(name),
                "points" to OpenUIArray(points),
            ),
        )

    private fun point(
        label: String,
        value: Double,
    ): OpenUIValue =
        OpenUIObject(
            listOf("label" to OpenUIValue.Str(label), "value" to OpenUIValue.Num(value)),
        )
}
