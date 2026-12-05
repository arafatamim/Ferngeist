package com.tamimarafat.ferngeist.feature.chat.genui.chart

import com.tamimarafat.ferngeist.feature.chat.genui.ChatGenUiLibrary
import com.tamimarafat.ferngeist.genui.GenUiInterpreter
import com.tamimarafat.ferngeist.genui.GenUiSnapshot
import com.tamimarafat.ferngeist.genui.GenUiValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A chart fence goes through the same interpreter and catalogue the app uses, then [parseChart].
 * A failure here is a fence an agent wrote correctly that Ferngeist would draw as nothing, or a
 * fence past a limit that it would try to draw — the two halves of the bad-payload rate.
 */
class ChartDataTest {
    private val library = ChatGenUiLibrary.library

    @Test
    fun parse_rootChartWithTwoLineSeries_returnsSeriesInOrder() {
        val source =
            """root = Chart("line", "Latency", [${series("p50", 12, 11)}, ${series("p95", 40, 38)}], "ms")"""

        val result = parse(source)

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
    fun parse_barChartWrappedInCard_isValidWithoutUnit() {
        val source = """root = Card("Runs", [Chart("bar", "Throughput", [${series("after", 1530, 1580)}])])"""

        val result = parse(source) as ChartParse.Valid

        assertEquals(ChartKind.BAR, result.chart.kind)
        assertNull(result.chart.unit)
    }

    @Test
    fun interpret_chartStatementWithoutRoot_isRejectedAsNoRoot() {
        // The catalogue's fallback entry is Card, so a chart must be named `root` or sit in a Card.
        val source = """chart = Chart("line", "Latency", [${series("p50", 1, 2)}])"""
        val snapshot = GenUiInterpreter(library).update(source, finished = true)

        assertNull(snapshot.root)
        assertEquals(listOf("no-root"), snapshot.errors.map { it.code.wireName })
    }

    @Test
    fun parse_chartAtEveryLimit_isValid() {
        val values = IntArray(MAX_CHART_POINTS) { it }
        val all = List(MAX_CHART_SERIES) { index -> series("s$index", *values) }.joinToString(", ")

        assertTrue(parse("""root = Chart("bar", "Edge", [$all])""") is ChartParse.Valid)
    }

    @Test
    fun parse_sourceOverByteLimit_failsAsSourceTooLarge() {
        // Multi-byte characters: the cap is bytes on the wire, not characters.
        val title = "é".repeat(MAX_CHART_SOURCE_BYTES / 2)

        assertInvalid(ChartFailure.SOURCE_TOO_LARGE, """root = Chart("bar", "$title", [${series("a", 1, 2)}])""")
    }

    @Test
    fun parse_moreSeriesThanLimit_failsAsTooManySeries() {
        val all = List(MAX_CHART_SERIES + 1) { index -> series("s$index", 1, 2) }.joinToString(", ")

        assertInvalid(ChartFailure.TOO_MANY_SERIES, """root = Chart("bar", "Wide", [$all])""")
    }

    @Test
    fun parse_morePointsThanLimit_failsAsTooManyPoints() {
        val values = IntArray(MAX_CHART_POINTS + 1) { it }

        assertInvalid(ChartFailure.TOO_MANY_POINTS, """root = Chart("line", "Long", [${series("a", *values)}])""")
    }

    @Test
    fun parse_valueOverflowingToInfinity_failsAsNonFiniteValue() {
        val source = """root = Chart("line", "Overflow", [{name: "a", points: [{label: "x", value: 1e999}]}])"""

        assertInvalid(ChartFailure.NON_FINITE_VALUE, source)
    }

    @Test
    fun parse_noSeriesOrSeriesWithoutPoints_failsAsEmptySeries() {
        assertInvalid(ChartFailure.EMPTY_SERIES, """root = Chart("line", "None", [])""")
        assertInvalid(ChartFailure.EMPTY_SERIES, """root = Chart("line", "Bare", [{name: "a", points: []}])""")
    }

    @Test
    fun parse_pointWithoutValue_failsAsMalformed() {
        assertInvalid(ChartFailure.MALFORMED, """root = Chart("line", "Gap", [{name: "a", points: [{label: "x"}]}])""")
    }

    @Test
    fun parse_logOutcome_namesTheChartLogEvent() {
        assertEquals("chart_ok", parse("""root = Chart("line", "Ok", [${series("a", 1, 2)}])""").logOutcome)
        assertEquals(
            "chart_invalid",
            parse("""root = Chart("line", "Gap", [{name: "a", points: [{label: "x"}]}])""").logOutcome,
        )
        val title = "é".repeat(MAX_CHART_SOURCE_BYTES / 2)
        assertEquals(
            "chart_oversize",
            parse("""root = Chart("bar", "$title", [${series("a", 1, 2)}])""").logOutcome,
        )
    }

    private fun assertInvalid(
        failure: ChartFailure,
        source: String,
    ) {
        assertEquals(ChartParse.Invalid(failure), parse(source))
    }

    /** Interprets [source] as a finished fence and parses its one chart; the catalogue must accept it. */
    private fun parse(source: String): ChartParse {
        val snapshot = GenUiInterpreter(library).update(source, finished = true)
        assertTrue(snapshot.errors.joinToString(), snapshot.errors.isEmpty())
        return parseChart(source, snapshot.chart())
    }

    private fun GenUiSnapshot.chart(): GenUiValue.Component {
        val root = checkNotNull(root) { "the fence has no entry" }
        if (root.type == "Chart") return root
        val children = root.children()
        return children.filterIsInstance<GenUiValue.Component>().single { it.type == "Chart" }
    }

    /** One series literal whose point labels are `p0`, `p1`, ... */
    private fun series(
        name: String,
        vararg values: Int,
    ): String =
        values
            .withIndex()
            .joinToString(", ", prefix = "{name: \"$name\", points: [", postfix = "]}") { (index, value) ->
                "{label: \"p$index\", value: $value}"
            }
}
