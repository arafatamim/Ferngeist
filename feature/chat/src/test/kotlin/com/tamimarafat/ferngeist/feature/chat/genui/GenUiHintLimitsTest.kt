package com.tamimarafat.ferngeist.feature.chat.genui

import com.tamimarafat.ferngeist.feature.chat.genui.chart.MAX_CHART_POINTS
import com.tamimarafat.ferngeist.feature.chat.genui.chart.MAX_CHART_SERIES
import com.tamimarafat.ferngeist.feature.chat.genui.chart.MAX_CHART_SOURCE_BYTES
import com.tamimarafat.ferngeist.feature.chat.genui.replies.MAX_REPLY_CHARS
import com.tamimarafat.ferngeist.feature.chat.genui.replies.MAX_REPLY_OPTIONS
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The shipped hint is the copy an agent reads, so the numbers it states must be the ones the
 * renderers' limits enforce. A drift here fails a test instead of letting a chart or a reply list
 * the hint invites be dropped by the app.
 */
class GenUiHintLimitsTest {
    private val hint: String =
        checkNotNull(javaClass.getResourceAsStream("/genui/genui_hint.md")) {
            "/genui/genui_hint.md is missing from the module's resources"
        }.bufferedReader()
            .use { it.readText() }

    @Test
    fun `the hint states the limits ChartData enforces`() {
        assertEquals(MAX_CHART_SERIES, statedLimit("series"))
        assertEquals(MAX_CHART_POINTS, statedLimit("points"))
        assertEquals(MAX_CHART_SOURCE_BYTES / 1024, statedLimit("KB"))
    }

    @Test
    fun `the hint states the limits ReplyData enforces`() {
        assertEquals(MAX_REPLY_OPTIONS, statedLimit("options"))
        assertEquals(MAX_REPLY_CHARS, statedLimit("characters"))
    }

    /** The count the hint puts before [unit], e.g. `4 series`, `24 points`, `4 KB`. */
    private fun statedLimit(unit: String): Int =
        Regex("""(\d+)\s*$unit""")
            .findAll(hint)
            .single()
            .groupValues[1]
            .toInt()
}
