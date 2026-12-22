package com.tamimarafat.ferngeist.feature.chat.openui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenUiPresentationTest {
    private val runA =
        OpenUiSeries(
            name = "Run A",
            points = listOf(OpenUiPoint("p50", 10.0), OpenUiPoint("p95", 20.0)),
        )
    private val runB =
        OpenUiSeries(
            name = "Run B",
            points = listOf(OpenUiPoint("p50", 5.0), OpenUiPoint("p95", 15.0)),
        )

    @Test
    fun `bar chart range always includes zero`() {
        val range = chartValueRange(listOf(runA, runB), OpenUiChartKind.BAR)

        assertEquals(0.0, range.start, 0.0)
        assertEquals(20.0, range.endInclusive, 0.0)
    }

    @Test
    fun `line chart range pads the data so points do not sit on the edge`() {
        val range = chartValueRange(listOf(runA), OpenUiChartKind.LINE)

        assertTrue(range.start < 10.0)
        assertTrue(range.endInclusive > 20.0)
    }

    @Test
    fun `chart values format compactly with their unit`() {
        assertEquals("12 ms", formatChartValue(12.0, "ms"))
        assertEquals("12.5 ms", formatChartValue(12.5, "ms"))
        assertEquals("25%", formatChartValue(25.0, "%"))
        assertEquals("3", formatChartValue(3.0, null))
    }

    @Test
    fun `architecture relation summaries name both ends and the label`() {
        val modules =
            listOf(
                OpenUiModule(id = "ui", name = "Chat UI"),
                OpenUiModule(id = "bridge", name = "ACP bridge"),
            )
        val relations =
            listOf(
                OpenUiRelation(from = "ui", to = "bridge", label = "reads"),
                OpenUiRelation(from = "bridge", to = "ui", label = "notifies"),
            )

        val ui = architectureRelationSummaries(relations, modules, "ui")
        val bridge = architectureRelationSummaries(relations, modules, "bridge")

        assertEquals(listOf("reads → ACP bridge", "ACP bridge → notifies"), ui)
        assertEquals(listOf("notifies → Chat UI", "Chat UI → reads"), bridge)
    }
}
