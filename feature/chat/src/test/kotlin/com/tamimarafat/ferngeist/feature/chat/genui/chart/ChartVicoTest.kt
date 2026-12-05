package com.tamimarafat.ferngeist.feature.chat.genui.chart

import com.tamimarafat.ferngeist.feature.chat.genui.ChatGenUiLibrary
import com.tamimarafat.ferngeist.genui.GenUiInterpreter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The legend's bitmask decides which series the plot draws and whether the empty state shows. */
class ChartVicoTest {
    private val source =
        """root = Chart("line", "Latency", [{name: "p50", points: [{label: "Mon", value: 1}]}, """ +
            """{name: "p95", points: [{label: "Mon", value: 2}]}])"""

    @Test
    fun visibleSeries_maskBits_selectTheMatchingSeries() {
        val chart = chart()

        assertEquals(listOf(chart.series[0]), chart.visibleSeries(mask = 0b01))
        assertEquals(chart.series, chart.visibleSeries(chart.initialMask))
    }

    @Test
    fun visibleSeries_noBitSet_leavesNothingToDraw() {
        assertTrue(chart().visibleSeries(mask = 0).isEmpty())
    }

    /** The same path the app takes: interpret the fence, then parse its `Chart` component. */
    private fun chart(): ChartData {
        val snapshot = GenUiInterpreter(ChatGenUiLibrary.library).update(source, finished = true)
        return (parseChart(source, checkNotNull(snapshot.root)) as ChartParse.Valid).chart
    }
}
