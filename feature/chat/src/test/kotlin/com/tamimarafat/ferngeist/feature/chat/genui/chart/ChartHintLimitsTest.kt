package com.tamimarafat.ferngeist.feature.chat.genui.chart

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The shipped hint is the copy an agent reads, so the numbers it states must be the ones
 * [ChartData]'s limits enforce. A drift here fails a test instead of letting a chart the hint
 * invites be dropped by the app.
 */
class ChartHintLimitsTest {
    private val hint: String =
        checkNotNull(javaClass.getResourceAsStream("/genui/chart_hint.md")) {
            "/genui/chart_hint.md is missing from the module's resources"
        }.bufferedReader()
            .use { it.readText() }

    @Test
    fun `the hint states the limits ChartData enforces`() {
        assertEquals(MAX_CHART_SERIES, statedLimit("series"))
        assertEquals(MAX_CHART_POINTS, statedLimit("points"))
        assertEquals(MAX_CHART_SOURCE_BYTES / 1024, statedLimit("KB"))
    }

    /** The count the hint puts before [unit], e.g. `4 series`, `24 points`, `4 KB`. */
    private fun statedLimit(unit: String): Int =
        Regex("""(\d+)\s*$unit""")
            .findAll(hint)
            .single()
            .groupValues[1]
            .toInt()
}
