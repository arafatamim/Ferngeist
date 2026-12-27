package com.tamimarafat.ferngeist.feature.chat.chart

import com.adamglin.compose.markdown.core.model.BlockNode
import com.tamimarafat.ferngeist.feature.chat.IncrementalMarkdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TableChartTest {
    @Test
    fun readChart_countsPerRule_plotsBarsFromFormattedCells() {
        val chart =
            read(
                "| # | Rule | Count | Verdict |",
                "| 1 | `MagicNumber` | **1,204** | fix |",
                "| 2 | `LongMethod` | 38 | keep |",
                "| 3 | `ReturnCount` | — | keep |",
                "| 4 | `MaxLine` | 7 | fix |",
                "| | **Total** | 1,249 | |",
            )

        assertEquals(
            ChartData(
                kind = ChartKind.BAR,
                rows = listOf(0, 1, 2, 3),
                labels = listOf("MagicNumber", "LongMethod", "ReturnCount", "MaxLine"),
                measures =
                    listOf(
                        Measure(2, "Count", null, listOf(1204.0, 38.0, null, 7.0), listOf("1,204", "38", "—", "7")),
                    ),
                shared = true,
            ),
            chart,
        )
    }

    @Test
    fun readChart_noTextColumn_labelsRowsByTheFirstNumber() {
        val chart = read("| Users | p95 (ms) |", "| 10 | 80 |", "| 100 | 95 |", "| 1000 | 240 |", "| 10000 | 900 |")

        assertEquals(listOf("10", "100", "1000", "10000"), chart?.labels)
        assertEquals(listOf("p95" to "ms"), chart?.measures?.map { it.name to it.unit })
    }

    @Test
    fun readChart_columnItCannotTrust_isLeftOut() {
        val chart =
            read(
                "| Test | Time | Passed | Size (MB) | Runs | Note (old) |",
                "| a | 950 ms | 12/12 | 4 KB | 30 | 10 |",
                "| b | 1.2 s | 11/12 | 5 KB | 50 | 20 |",
                "| c | 800 ms | 12/12 | 6 KB | 40 | 30 |",
                "| d | 700 ms | 12/12 | 7 KB | 20 | 40 |",
            )

        assertEquals(listOf("Runs", "Note (old)"), chart?.measures?.map { it.name })
    }

    @Test
    fun readChart_tableThatShowsNoShape_staysATable() {
        val refused =
            mapOf(
                "prose" to arrayOf("| Check | Result |", "| vet | clean |", "| test | ok |", "| build | ok |"),
                "two rows" to arrayOf("| Arm | N |", "| a | 10 |", "| b | 20 |"),
                "two rows and a total" to arrayOf("| Arm | N |", "| a | 10 |", "| b | 20 |", "| Total | 30 |"),
                "repeated label" to arrayOf("| Model | N |", "| x | 10 |", "| x | 20 |", "| y | 30 |"),
                "blank label" to arrayOf("| Model | N |", "| x | 10 |", "| | 20 |", "| y | 30 |"),
                "row numbers only" to arrayOf("| # | Task |", "| 1 | a |", "| 2 | b |", "| 3 | c |"),
                "equal values" to arrayOf("| Arm | N |", "| a | 40 |", "| b | 40 |", "| c | 40 |"),
                "small counts" to arrayOf("| Arm | N |", "| a | 9 |", "| b | 2 |", "| c | 0 |"),
                "negative bars" to arrayOf("| Arm | Change |", "| a | -4% |", "| b | 2% |", "| c | 1% |"),
                "two values" to arrayOf("| Arm | N |", "| a | 10 |", "| b | 20 |", "| c | — |"),
            )
        refused.forEach { (name, table) -> assertNull(name, read(*table)) }
    }

    @Test
    fun tableBars_followTheTablesOwnRows() {
        val chart =
            read(
                "| # | Rule | N |",
                "| 1 | Total | 100 |",
                "| 2 | a | 40 |",
                "| 3 | b | — |",
                "| 4 | c | 0 |",
                "| 5 | d | 10 |",
            )

        assertEquals(TableBars(column = 2, fractions = mapOf(1 to 1f, 4 to 0.25f)), chart?.tableBars())
    }

    @Test
    fun tableBars_severalMeasuresOrALine_belongBelowTheTable() {
        val grouped =
            read(
                "| Arm | A | B |",
                "| x | 10 | 20 |",
                "| y | 20 | 30 |",
                "| z | 30 | 40 |",
                "| w | 40 | 50 |",
            )
        val line = read("| Day | N |", "| Mon | 10 |", "| Tue | 20 |", "| Wed | 30 |", "| Thu | 40 |")

        assertEquals(2, grouped?.measures?.size)
        assertEquals(ChartKind.LINE, line?.kind)
        assertNull(grouped?.tableBars())
        assertNull(line?.tableBars())
    }

    @Test
    fun readChart_rowLimits_applyOnlyToAChartBelowItsTable() {
        fun rows(count: Int): Array<String> =
            arrayOf("| Rule | N | M |") + Array(count) { "| rule${'a' + it} | 1$it | 2$it |" }
        val oneMeasure = arrayOf("| Rule | N |") + Array(40) { "| rule${'A' + it} | $it |" }

        assertNotNull(read(*oneMeasure)?.tableBars())
        assertNull(read(*rows(3)))
        assertNotNull(read(*rows(4)))
        assertNotNull(read(*rows(12)))
        assertNull(read(*rows(13)))
        assertNotNull(read(*rows(30), request = ChartRequest()))
        assertNull(read(*rows(31), request = ChartRequest()))
    }

    @Test
    fun readChart_severalMeasures_shareAnAxisOnlyWhenComparable() {
        fun shared(
            header: String,
            a: String,
            b: String,
        ): Boolean? {
            val rows = arrayOf("| x | $a | $b |", "| y | 20 | 30 |", "| z | 30 | 40 |", "| w | 25 | 35 |")
            return read("| Test | $header |", *rows)?.shared
        }

        assertEquals(true, shared("main (ms) | branch (ms)", "10", "300"))
        assertEquals(false, shared("main (ms) | branch (ms)", "10", "301"))
        assertEquals(false, shared("time (ms) | size (MB)", "10", "20"))
        assertEquals(false, shared("distance (m) | mass (kg)", "10", "20"))
    }

    @Test
    fun readChart_plainTable_drawsALineOnlyOverEvenSteps() {
        val lines =
            listOf(
                "1 2 3 4",
                "0.1 0.2 0.3 0.4",
                "2026-01-31 2026-02-01 2026-02-02 2026-02-03",
                "2026-01-15 2026-02-15 2026-03-15 2026-04-15",
                "2026-11 2026-12 2027-01 2027-02",
                "Nov Dec Jan Feb",
                "Monday Tuesday Wednesday Thursday",
                "b101 b102 b103 b104",
                "v1.8 v1.9 v1.10 v2.0",
                "1.9.0 1.9.1 1.10.0 2.0.0",
            )
        val bars =
            listOf(
                "1 2 3",
                "1k 10k 100k 1M",
                "2026-01-01 2026-01-02 2026-01-09 2026-01-10",
                "b101 b102 b110 b111",
                "4 3 2 1",
                "Jan Mar May Jul",
                "group1 group2 group3 group4",
                "v1.10 v1.9 v1.8 v1.7",
            )
        lines.forEach { assertEquals(it, ChartKind.LINE, kindOver(it)) }
        bars.forEach { assertEquals(it, ChartKind.BAR, kindOver(it)) }
    }

    @Test
    fun readChart_requestedKind_winsUnlessTheLineWouldMisplaceValues() {
        assertEquals(ChartKind.BAR, kindOver("1 2 3 4", ChartRequest(ChartKind.BAR)))
        assertEquals(ChartKind.LINE, kindOver("alpha beta gamma", ChartRequest(ChartKind.LINE)))
        assertEquals(ChartKind.BAR, kindOver("10 100 1000 10000", ChartRequest(ChartKind.LINE)))
        assertEquals(ChartKind.BAR, kindOver("Jan Feb Apr", ChartRequest(ChartKind.LINE)))
        assertEquals(ChartKind.LINE, kindOver("Jan Mar May", ChartRequest(ChartKind.LINE)))
    }

    @Test
    fun readChart_negativeValues_areDrawnOnALine() {
        val chart = read("| Day | Change |", "| Mon | -4% |", "| Tue | 2% |", "| Wed | 1% |", "| Thu | 0% |")

        assertEquals(ChartKind.LINE, chart?.kind)
    }

    @Test
    fun readChart_lineWithAGap_isNotDrawn_butMayStartLate() {
        val gap = read("| Day | N |", "| Mon | 10 |", "| Tue | — |", "| Wed | 30 |", "| Thu | 40 |")
        val late = read("| Day | N |", "| Mon | — |", "| Tue | 20 |", "| Wed | 30 |", "| Thu | 40 |")

        assertNull(gap)
        assertEquals(listOf(null, 20.0, 30.0, 40.0), late?.measures?.single()?.values)
    }

    private fun kindOver(
        labels: String,
        request: ChartRequest? = null,
    ): ChartKind? {
        val rows = labels.split(' ').mapIndexed { index, label -> "| $label | ${index * index + 10} |" }
        return read("| At | Value |", *rows.toTypedArray(), request = request)?.kind
    }

    private fun read(
        vararg lines: String,
        request: ChartRequest? = null,
    ): ChartData? {
        val divider = "| - ".repeat(lines.first().count { it == '|' } - 1) + "|"
        val source = (listOf(lines.first(), divider) + lines.drop(1)).joinToString("\n", postfix = "\n")
        val blocks = IncrementalMarkdown().apply { update(source) }.document.blocks
        return (blocks.single() as BlockNode.TableBlock).readChart(request)
    }
}
