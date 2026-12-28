package com.tamimarafat.ferngeist.feature.chat.chart

import com.adamglin.compose.markdown.core.model.BlockNode
import com.tamimarafat.ferngeist.feature.chat.IncrementalMarkdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The info line and body of a `chart` fence: a permanent format, and one other tools use too. */
class ChartFenceTest {
    @Test
    fun infoLine_givesTheKindAndTitle_andBothAreOptional() {
        assertEquals(ChartKind.LINE to "p95 by build", read("chart line \"p95 by build\""))
        assertEquals(ChartKind.BAR to null, read("Chart BAR"))
        assertEquals(null to "Files", read("chart \"Files\""))
        assertEquals(null to null, read("chart"))
        assertEquals("an unknown kind is ignored", null to "Files", read("chart pie \"Files\""))
        assertEquals("a blank title is none", ChartKind.BAR to null, read("chart bar \" \""))
    }

    @Test
    fun otherFences_areNotChartFences() {
        assertTrue(fence("chart", TABLE).isChartFence)
        listOf("", "charts", "chart.js", "kotlin", "replies").forEach { assertFalse(it, fence(it, TABLE).isChartFence) }
    }

    @Test
    fun body_mustBeExactlyOneTable() {
        listOf(
            "",
            """
            |{"type": "bar"}
            |
            """.trimMargin(),
            "| Test | Time |\n",
            "$TABLE\nAnd a note.\n",
            "$TABLE\n$TABLE",
        ).forEach { assertNull(it, fence("chart bar", it).readChartFence()) }
    }

    private fun read(info: String): Pair<ChartKind?, String?>? =
        fence(info, TABLE).readChartFence()?.let { it.request.kind to it.title }

    private fun fence(
        info: String,
        body: String,
    ): BlockNode.FencedCodeBlock {
        val blocks = IncrementalMarkdown().apply { update("```$info\n$body```\n") }.document.blocks
        return blocks.single() as BlockNode.FencedCodeBlock
    }

    private companion object {
        const val TABLE = """| Test | Time |
|---|---|
| parse | 30 |
| draw | 60 |
"""
    }
}
