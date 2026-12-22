@file:OptIn(OpenUIInternalApi::class)

package com.tamimarafat.ferngeist.feature.chat.genui.chart

import com.adamglin.compose.markdown.core.model.BlockNode
import com.openui.lang.EvaluationContext
import com.openui.lang.Library
import com.openui.lang.OpenUIArray
import com.openui.lang.OpenUIElement
import com.openui.lang.OpenUIInternalApi
import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue
import com.tamimarafat.ferngeist.core.model.SessionHint
import com.tamimarafat.ferngeist.feature.chat.IncrementalMarkdown
import com.tamimarafat.ferngeist.feature.chat.genui.ChatGenUiLibrary
import com.tamimarafat.ferngeist.feature.chat.genui.isGenUiFence
import com.tamimarafat.ferngeist.feature.chat.genui.isOversizeFence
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

    /** Null means the app would draw no chart: an oversize fence, or one [parseChart] or the catalogue fails. */
    private fun scoreFence(source: String): List<ChartData>? {
        if (isOversizeFence(source)) return null
        val result = langLibrary.stream().set(source, complete = true)
        val charts = result.evaluateRoot(EvaluationContext())?.charts().orEmpty()
        val parsed = charts.map { parseChart(it.kind, it.title, it.series, it.unit) }
        val valid = parsed.isNotEmpty() && parsed.all { it is ChartParse.Valid }
        return if (valid && result.meta.errors.none { it.severity == null }) {
            parsed.map { (it as ChartParse.Valid).chart }
        } else {
            null
        }
    }

    /** The typed props the `Chart` component would receive, read from the parser's tree. */
    private fun OpenUIValue.charts(): List<RawChart> =
        when (this) {
            is OpenUIElement ->
                (if (typeName == "Chart") listOfNotNull(chart()) else emptyList()) +
                    props.keys.flatMap { key -> props[key]?.charts().orEmpty() }
            is OpenUIArray -> items.flatMap { it.charts() }
            else -> emptyList()
        }

    private fun OpenUIElement.chart(): RawChart? {
        val kind = chartKind((props["kind"] as? OpenUIValue.Str)?.value)
        val title = (props["title"] as? OpenUIValue.Str)?.value
        val series =
            (props["series"] as? OpenUIArray)
                ?.items
                ?.map { it.series() }
                ?.takeIf { list -> list.all { it != null } }
        val unit = (props["unit"] as? OpenUIValue.Str)?.value
        return if (kind != null && title != null && series != null) {
            RawChart(kind, title, series.filterNotNull(), unit)
        } else {
            null
        }
    }

    private fun chartKind(wire: String?): ChartKind? =
        when (wire) {
            "line" -> ChartKind.LINE
            "bar" -> ChartKind.BAR
            else -> null
        }

    private fun OpenUIValue.series(): ChartSeries? {
        val obj = this as? OpenUIObject
        val name = (obj?.get("name") as? OpenUIValue.Str)?.value
        val points = (obj?.get("points") as? OpenUIArray)?.items?.map { it.point() }
        return if (name != null && points != null && points.all { it != null }) {
            ChartSeries(name, points.filterNotNull())
        } else {
            null
        }
    }

    private fun OpenUIValue.point(): ChartPoint? {
        val obj = this as? OpenUIObject ?: return null
        val label = (obj["label"] as? OpenUIValue.Str)?.value ?: return null
        val value = (obj["value"] as? OpenUIValue.Num)?.value ?: return null
        return ChartPoint(label, value)
    }

    private data class RawChart(
        val kind: ChartKind,
        val title: String,
        val series: List<ChartSeries>,
        val unit: String?,
    )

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
        val langLibrary: Library by lazy { Library.fromJson(ChatGenUiLibrary.library.specJson) }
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
