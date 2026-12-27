package com.tamimarafat.ferngeist.feature.chat.chart

import com.adamglin.compose.markdown.core.model.BlockNode
import com.tamimarafat.ferngeist.feature.chat.IncrementalMarkdown
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Review tool (`docs/designs/table-charts.md`), not a regression test: it runs only with
 * `-Dchart.transcripts=<dir>`, reads every `*.md` reply under it and writes each distinct table with
 * [readChart]'s decision to `build/reports/table-charts.md`, for a person to judge.
 */
class TableChartReportTest {
    @Test
    fun report_transcriptDirectoryGiven_listsEveryTableWithItsDecision() {
        val directory = System.getProperty(PROPERTY)
        assumeTrue("pass -D$PROPERTY=<dir> to review saved replies", directory != null)
        val tables =
            File(checkNotNull(directory))
                .walk()
                .filter { it.isFile && it.extension == "md" }
                .sortedBy { it.path }
                .flatMap { tablesIn(it.readText()) }
                .distinctBy { it.first }
                .toList()
        val (charted, refused) =
            tables.map { (source, table) -> source to table.readChart() }.partition { it.second != null }
        val report =
            buildString {
                appendLine("${tables.size} distinct tables: ${charted.size} charted, ${refused.size} left as tables.")
                appendLine("\n# Charted")
                charted.forEach { (source, chart) -> appendLine("\n${checkNotNull(chart).summary()}\n\n$source") }
                appendLine("\n# Left as tables")
                refused.forEach { (source, _) -> appendLine("\n---\n\n$source") }
            }
        File("build/reports/table-charts.md").apply { parentFile?.mkdirs() }.writeText(report)
    }

    private fun tablesIn(reply: String): List<Pair<String, BlockNode.TableBlock>> {
        val blocks = IncrementalMarkdown().apply { update(reply) }.document.blocks
        return blocks
            .flatMap { it.tables() }
            .map { reply.substring(it.range.start, it.range.endExclusive).trim() to it }
    }

    private fun BlockNode.tables(): List<BlockNode.TableBlock> =
        when (this) {
            is BlockNode.TableBlock -> listOf(this)
            is BlockNode.BlockQuote -> children.flatMap { it.tables() }
            is BlockNode.ListBlock -> items.flatMap { it.tables() }
            is BlockNode.ListItem -> children.flatMap { it.tables() }
            else -> emptyList()
        }

    private fun ChartData.summary(): String {
        val columns = measures.joinToString { "${it.name} [${it.unit ?: "no unit"}] = ${it.values}" }
        val place = if (tableBars() == null) "below the table" else "inside the table"
        return "## $kind $place, ${if (shared) "shared axis" else "one at a time"}\n\n$labels\n\n$columns"
    }

    private companion object {
        const val PROPERTY = "chart.transcripts"
    }
}
