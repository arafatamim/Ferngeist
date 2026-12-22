package com.tamimarafat.ferngeist.feature.chat.genui.chart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The plot maps every series onto one stable category axis and keeps each series' own colour slot. */
class ChartPlotTest {
    private val twoSeries =
        chart(
            series("p50", "Mon" to 1.0, "Tue" to 2.0, "Wed" to 3.0),
            series("p95", "Mon" to 10.0, "Wed" to 30.0),
        )

    @Test
    fun hiddenFirstSeries_keepsSecondSeriesSlot() {
        val plot = twoSeries.plot(mask = 0b10)

        assertEquals(listOf(1), plot.series.map { it.slot })
        assertEquals("p95", plot.series.single().name)
    }

    @Test
    fun categories_areTheSameForEveryMask() {
        val expected = listOf("Mon", "Tue", "Wed")

        (0..twoSeries.initialMask).forEach { mask ->
            assertEquals(expected, twoSeries.plot(mask).categories)
        }
    }

    @Test
    fun unequalLabels_putTheSharedLabelOnItsAxisPosition() {
        val p95 = twoSeries.plot(twoSeries.initialMask).series[1]

        assertEquals(listOf("Mon", "Tue", "Wed"), twoSeries.plot(twoSeries.initialMask).categories)
        assertEquals(listOf(0, 2), p95.x)
        assertEquals(listOf(10.0, 30.0), p95.y)
    }

    @Test
    fun newLabel_rightAfterItsPredecessor() {
        val chart =
            chart(
                series("a", "Mon" to 1.0, "Wed" to 3.0),
                series("b", "Mon" to 10.0, "Tue" to 20.0, "Wed" to 30.0),
            )

        assertEquals(listOf("Mon", "Tue", "Wed"), chart.plot(chart.initialMask).categories)
    }

    @Test
    fun firstLabelOfLaterSeries_beforeItsNextKnownLabel() {
        val chart =
            chart(
                series("a", "Tue" to 1.0),
                series("b", "Mon" to 10.0, "Tue" to 20.0),
            )

        assertEquals(listOf("Mon", "Tue"), chart.plot(chart.initialMask).categories)
    }

    @Test
    fun firstLabelOfLaterSeries_appendsWhenNothingKnownFollows() {
        val chart =
            chart(
                series("a", "Mon" to 1.0, "Tue" to 2.0),
                series("b", "Wed" to 10.0, "Thu" to 20.0),
            )

        assertEquals(listOf("Mon", "Tue", "Wed", "Thu"), chart.plot(chart.initialMask).categories)
    }

    @Test
    fun repeatedLabels_staySeparate() {
        val chart =
            chart(
                series(
                    "months",
                    "J" to 1.0,
                    "F" to 2.0,
                    "M" to 3.0,
                    "A" to 4.0,
                    "M" to 5.0,
                    "J" to 6.0,
                    "J" to 7.0,
                ),
            )

        val plot = chart.plot(chart.initialMask)

        assertEquals(listOf("J", "F", "M", "A", "M", "J", "J"), plot.categories)
        assertEquals((0..6).toList(), plot.series.single().x)
        assertEquals(listOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0), plot.series.single().y)
    }

    @Test
    fun seriesInAnotherLabelOrder_hasAscendingXAndMatchedValues() {
        val chart =
            chart(
                series("p50", "Mon" to 1.0, "Tue" to 2.0, "Wed" to 3.0),
                series("p95", "Wed" to 30.0, "Mon" to 10.0),
            )

        val p95 = chart.plot(chart.initialMask).series[1]

        assertEquals(listOf(0, 2), p95.x)
        assertEquals(listOf(10.0, 30.0), p95.y)
    }

    @Test
    fun noVisibleSeries_leavesAnEmptySeriesList() {
        val plot = twoSeries.plot(mask = 0)

        assertTrue(plot.series.isEmpty())
        assertEquals(listOf("Mon", "Tue", "Wed"), plot.categories)
    }

    @Test
    fun maskHelpers_selectAndToggleSeriesBySlot() {
        assertEquals(0b11, twoSeries.initialMask)
        assertTrue(twoSeries.initialMask.isSeriesVisible(0))
        assertEquals(0b10, twoSeries.initialMask.toggleSeries(0))
        assertEquals(listOf(twoSeries.series[1]), twoSeries.visibleSeries(0b10))
        assertTrue(twoSeries.visibleSeries(mask = 0).isEmpty())
    }

    private fun chart(vararg series: ChartSeries): ChartData =
        ChartData(ChartKind.LINE, "Latency", series.toList(), unit = null)

    private fun series(
        name: String,
        vararg points: Pair<String, Double>,
    ): ChartSeries = ChartSeries(name, points.map { (label, value) -> ChartPoint(label, value) })
}
