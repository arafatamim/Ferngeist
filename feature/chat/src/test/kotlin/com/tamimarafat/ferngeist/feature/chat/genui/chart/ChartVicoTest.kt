package com.tamimarafat.ferngeist.feature.chat.genui.chart

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The legend's bitmask decides which series the plot draws and whether the empty state shows. */
class ChartVicoTest {
    private val chart =
        ChartData(
            kind = ChartKind.LINE,
            title = "Latency",
            series =
                listOf(
                    ChartSeries("p50", listOf(ChartPoint("Mon", 1.0))),
                    ChartSeries("p95", listOf(ChartPoint("Mon", 2.0))),
                ),
            unit = null,
        )

    @Test
    fun visibleSeries_maskBits_selectTheMatchingSeries() {
        assertEquals(listOf(chart.series[0]), chart.visibleSeries(mask = 0b01))
        assertEquals(chart.series, chart.visibleSeries(chart.initialMask))
    }

    @Test
    fun visibleSeries_noBitSet_leavesNothingToDraw() {
        assertTrue(chart.visibleSeries(mask = 0).isEmpty())
    }
}
