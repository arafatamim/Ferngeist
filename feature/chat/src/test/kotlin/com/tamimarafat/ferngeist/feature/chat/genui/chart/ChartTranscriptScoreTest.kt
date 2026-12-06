package com.tamimarafat.ferngeist.feature.chat.genui.chart

import com.adamglin.compose.markdown.core.model.BlockNode
import com.tamimarafat.ferngeist.core.model.SessionHint
import com.tamimarafat.ferngeist.feature.chat.IncrementalMarkdown
import com.tamimarafat.ferngeist.feature.chat.genui.ChatGenUiLibrary
import com.tamimarafat.ferngeist.feature.chat.genui.isGenUiFence
import com.tamimarafat.ferngeist.genui.GenUiInterpreter
import com.tamimarafat.ferngeist.genui.GenUiValue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import kotlin.math.abs

/**
 * Stage 0 scoring tool (`docs/validation/openui-chart.md`), not a regression test: it runs only with
 * `-Dchart.transcripts=<dir>` and writes the metrics table to `build/reports/chart-score.md`.
 *
 * Each `*.md` file under the directory is one run: `key: value` header lines (`prompt`, `category`,
 * `arm`, `agent`, `model`, optional `input_tokens`), a `---` line, then the agent's reply verbatim.
 * Fences go through the same markdown routing, interpreter, catalogue and [parseChart] the app uses.
 */
class ChartTranscriptScoreTest {
    @Test
    fun score_transcriptDirectoryGiven_writesMetricsTable() {
        val directory = System.getProperty(PROPERTY)
        assumeTrue("pass -D$PROPERTY=<dir> to score saved transcripts", directory != null)
        val runs =
            File(checkNotNull(directory))
                .walk()
                .filter { it.isFile && it.extension == "md" }
                .sortedBy { it.path }
                .map(::readRun)
                .toList()
        check(runs.isNotEmpty()) { "no *.md transcripts under $directory" }

        val report = report(runs.map(::analyse))
        File("build/reports/chart-score.md").apply { parentFile?.mkdirs() }.writeText(report)
        println(report)
    }

    private fun readRun(file: File): Run {
        val text = file.readText()
        check(SEPARATOR in text) { "${file.name}: no '---' line after the header" }
        val fields =
            text
                .substringBefore(SEPARATOR)
                .lines()
                .filter { ':' in it }
                .associate { it.substringBefore(':').trim() to it.substringAfter(':').trim() }

        fun field(key: String) = checkNotNull(fields[key]) { "${file.name}: missing '$key'" }
        val category = field("category")
        check(category in CATEGORIES) { "${file.name}: category must be one of $CATEGORIES" }
        val arm = field("arm")
        check(arm == "A" || arm == "B") { "${file.name}: arm must be A or B" }
        return Run(
            category = category,
            arm = arm,
            agent = "${field("agent")} / ${field("model")}",
            inputTokens = fields["input_tokens"]?.toInt(),
            reply = text.substringAfter(SEPARATOR),
        )
    }

    private fun analyse(run: Run): Scored {
        // shortcut: top-level blocks only; a fence or table nested in a list or quote is not seen.
        val blocks = IncrementalMarkdown().apply { update(run.reply) }.document.blocks
        val fences = blocks.filterIsInstance<BlockNode.FencedCodeBlock>().filter { it.isGenUiFence }
        val prose =
            fences.sortedByDescending { it.range.start }.fold(run.reply) { text, fence ->
                text.removeRange(fence.range.start, fence.range.endExclusive)
            }
        return Scored(
            run = run,
            fenceCount = fences.size,
            chartFences = fences.map { it.literal }.filter { CHART_CALL.containsMatchIn(it) }.map(::scoreFence),
            proseNumbers = NUMBER.findAll(prose).mapNotNull { it.value.replace(",", "").toDoubleOrNull() }.toSet(),
            chartableTable = blocks.filterIsInstance<BlockNode.TableBlock>().any { it.isChartable(run.reply) },
        )
    }

    /** Null means the fence fails the catalogue or [parseChart]: the app would draw no chart. */
    private fun scoreFence(source: String): List<ChartData>? {
        val snapshot = GenUiInterpreter(ChatGenUiLibrary.library).update(source, finished = true)
        val root = snapshot.root ?: return null
        if (snapshot.errors.any { !it.warning }) return null
        val parsed = root.charts().map { parseChart(source, it) }
        if (parsed.isEmpty() || parsed.any { it is ChartParse.Invalid }) return null
        return parsed.map { (it as ChartParse.Valid).chart }
    }

    private fun GenUiValue.charts(): List<GenUiValue.Component> =
        when (this) {
            is GenUiValue.Component -> listOfNotNull(takeIf { type == "Chart" }) + props.values.flatMap { it.charts() }
            is GenUiValue.Arr -> items.flatMap { it.charts() }
            else -> emptyList()
        }

    /** 2 to 24 data rows and one column whose every data cell is a number (protocol, table coverage). */
    private fun BlockNode.TableBlock.isChartable(reply: String): Boolean {
        if (rows.size !in 2..MAX_CHART_POINTS) return false
        val cells = rows.map { row -> row.cells.map { reply.substring(it.range.start, it.range.endExclusive) } }
        return header.cells.indices.any { column ->
            cells.all { row -> row.getOrNull(column)?.let(::isNumericCell) == true }
        }
    }

    private fun isNumericCell(cell: String): Boolean = NUMERIC_CELL.matches(cell.replace(CELL_NOISE, "").trim())

    private fun report(scored: List<Scored>): String {
        val stream = checkNotNull(javaClass.getResourceAsStream("/genui/genui_hint.md"))
        val hint = SessionHint.wrap(stream.bufferedReader().use { it.readText() }).toByteArray().size
        return buildString {
            append("| Agent / model | Fence rate (B) | Bad payload (B) | Unfaithful (B) | Clean fences (B) ")
            appendLine("| Table coverage (A) | Input tokens A / B / added |")
            appendLine("| - | - | - | - | - | - | - |")
            scored.groupBy { it.run.agent }.forEach { (agent, runs) -> appendLine(row(agent, runs)) }
            appendLine()
            appendLine("Hint: $hint bytes, about ${hint / BYTES_PER_TOKEN} tokens (bytes / $BYTES_PER_TOKEN estimate).")
        }
    }

    private fun row(
        agent: String,
        runs: List<Scored>,
    ): String {
        val (armA, armB) = runs.partition { it.run.arm == "A" }
        val worthyA = armA.filter { it.run.category == COMPONENT_WORTHY }
        val worthyB = armB.filter { it.run.category == COMPONENT_WORTHY }
        val fences = armB.flatMap { it.chartFences }
        val charts = armB.flatMap { run -> run.charts().map { run to it } }
        val cleanRuns = armB.filter { it.run.category == SINGLE_VALUE || it.run.category == TEXT_ONLY }
        val tokensA = armA.mapNotNull { it.run.inputTokens }.average()
        val tokensB = armB.mapNotNull { it.run.inputTokens }.average()
        return listOf(
            agent,
            rate(worthyB.count { it.chartFences.isNotEmpty() }, worthyB.size),
            rate(fences.count { it == null }, fences.size),
            rate(charts.count { (run, chart) -> !run.isFaithful(chart) }, charts.size),
            cleanRuns.sumOf { it.fenceCount }.toString(),
            rate(worthyA.count { it.chartableTable }, worthyA.size),
            "%.0f / %.0f / %.0f".format(Locale.ROOT, tokensA, tokensB, tokensB - tokensA),
        ).joinToString(" | ", prefix = "| ", postfix = " |")
    }

    private fun Scored.charts(): List<ChartData> = chartFences.filterNotNull().flatten()

    /**
     * Every charted value appears as a number in the reply's text outside fences. Signs are ignored,
     * because "3-5" in prose reads as 3 and 5.
     * shortcut: a value written as 1.2k or 1.2M counts as unfaithful; read the flagged runs.
     */
    private fun Scored.isFaithful(chart: ChartData): Boolean =
        chart.series.all { series -> series.points.all { abs(it.value) in proseNumbers } }

    private fun rate(
        count: Int,
        total: Int,
    ): String = if (total == 0) "n/a" else "$count/$total (${count * PERCENT / total}%)"

    private data class Run(
        val category: String,
        val arm: String,
        val agent: String,
        val inputTokens: Int?,
        val reply: String,
    )

    private data class Scored(
        val run: Run,
        val fenceCount: Int,
        /** One entry per `openui` fence that calls `Chart`; null when it would draw no chart. */
        val chartFences: List<List<ChartData>?>,
        val proseNumbers: Set<Double>,
        val chartableTable: Boolean,
    )

    private companion object {
        const val PROPERTY = "chart.transcripts"
        const val SEPARATOR = "\n---\n"
        const val COMPONENT_WORTHY = "component-worthy"
        const val SINGLE_VALUE = "single-value"
        const val TEXT_ONLY = "text-only"
        val CATEGORIES = setOf(COMPONENT_WORTHY, SINGLE_VALUE, "missing-data", TEXT_ONLY)
        const val BYTES_PER_TOKEN = 4
        const val PERCENT = 100
        val CHART_CALL = Regex("""\bChart\s*\(""")
        val NUMBER = Regex("""\d[\d,]*(?:\.\d+)?""")
        val CELL_NOISE = Regex("""[,%*`|]""")
        val NUMERIC_CELL = Regex("""[-+]?(?:\d+(?:\.\d*)?|\.\d+)\s*[\p{L}/°µ]*""")
    }
}
