package com.tamimarafat.ferngeist.feature.chat.genui

import com.tamimarafat.ferngeist.feature.chat.genui.chart.MAX_CHART_POINTS
import com.tamimarafat.ferngeist.feature.chat.genui.chart.MAX_CHART_SERIES
import com.tamimarafat.ferngeist.feature.chat.genui.map.MAX_MAP_EDGES
import com.tamimarafat.ferngeist.feature.chat.genui.map.MAX_MAP_LABEL_CHARS
import com.tamimarafat.ferngeist.feature.chat.genui.map.MAX_MAP_NODES
import com.tamimarafat.ferngeist.feature.chat.genui.map.MAX_MAP_NOTE_CHARS
import com.tamimarafat.ferngeist.feature.chat.genui.map.MAX_MAP_PATH_CHARS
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
        assertEquals(MAX_GENUI_SOURCE_BYTES / 1024, statedLimit("KB"))
    }

    @Test
    fun `the hint states the limits ReplyData enforces`() {
        assertEquals(MAX_REPLY_OPTIONS, statedLimit("options"))
        assertEquals(MAX_REPLY_CHARS, statedLimit("characters"))
    }

    @Test
    fun `the hint states the limits ArchMapData enforces`() {
        assertEquals(MAX_MAP_NODES, statedLimit("nodes"))
        assertEquals(MAX_MAP_EDGES, statedLimit("edges"))
        // "chars" is stated three times, so each number is anchored to its own phrase.
        assertEquals(MAX_MAP_LABEL_CHARS, phraseLimit("""labels under (\d+) chars"""))
        assertEquals(MAX_MAP_NOTE_CHARS, phraseLimit("""notes under (\d+) chars"""))
        assertEquals(MAX_MAP_PATH_CHARS, phraseLimit("""paths under (\d+) chars"""))
    }

    /** The count the hint puts before [unit], e.g. `4 series`, `24 points`, `4 KB`. */
    private fun statedLimit(unit: String): Int =
        Regex("""(\d+)\s*$unit""")
            .findAll(hint)
            .single()
            .groupValues[1]
            .toInt()

    private fun phraseLimit(phrase: String): Int =
        Regex(phrase)
            .findAll(hint)
            .single()
            .groupValues[1]
            .toInt()
}
