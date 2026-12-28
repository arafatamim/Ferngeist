package com.tamimarafat.ferngeist.feature.chat.chart

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.feature.chat.IncrementalMarkdown
import com.tamimarafat.ferngeist.feature.chat.R
import com.tamimarafat.ferngeist.feature.chat.genui.fencePlacement
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownBlocks
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownHost

/** The chart below a table, with chips to choose its measures when there are several. */
@Composable
internal fun ChartBlock(
    chart: ChartData,
    modifier: Modifier = Modifier,
) {
    var shown by rememberShown(chart)
    val colors = with(MaterialTheme.colorScheme) { listOf(primary, tertiary, secondary, onSurfaceVariant) }
    val all =
        remember(chart, colors) {
            chart.measures.mapIndexed { index, measure -> ColoredMeasure(measure, colors[index % colors.size]) }
        }
    val drawn = remember(all, shown) { all.filterIndexed { index, _ -> index in shown } }
    // The table above holds the same text, so selecting across both would copy it twice.
    DisableSelection {
        Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (all.size > 1) {
                MeasureChips(all = all, shown = shown, onSelect = { shown = chart.select(shown, it) })
            } else {
                Text(text = all.single().measure.title, style = MaterialTheme.typography.labelMedium)
            }
            when (chart.kind) {
                ChartKind.BAR -> {
                    ChartBars(labels = chart.labels, drawn = drawn)
                }

                ChartKind.LINE -> {
                    ChartLines(
                        labels = chart.labels,
                        drawn = drawn,
                        description =
                            stringResource(
                                R.string.chart_canvas_description,
                                drawn.joinToString { it.measure.title },
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun MeasureChips(
    all: List<ColoredMeasure>,
    shown: Set<Int>,
    onSelect: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        all.forEachIndexed { index, (measure, color) ->
            FilterChip(
                selected = index in shown,
                onClick = { onSelect(index) },
                label = { Text(measure.title) },
                leadingIcon = { Box(Modifier.size(10.dp).background(color, CircleShape)) },
            )
        }
    }
}

/**
 * Which measures are on show, by index. They are saved with the chart they belong to because
 * rememberSaveable restores by position alone: a choice made for one table would otherwise land on
 * whatever table holds the slot after a reload. The key is text, as an enum's own hash changes with
 * the process.
 */
@Composable
private fun rememberShown(chart: ChartData) =
    chart.toString().hashCode().let { key ->
        val saver =
            listSaver<Set<Int>, Int>(
                save = { shown -> listOf(key) + shown },
                restore = { saved -> if (saved.first() == key) saved.drop(1).toSet() else chart.initiallyShown },
            )
        rememberSaveable(key, stateSaver = saver) { mutableStateOf(chart.initiallyShown) }
    }

private val ChartData.initiallyShown: Set<Int>
    get() = if (shared) measures.indices.toSet() else setOf(0)

/** Measures on one axis switch on and off, though never the last one; others replace each other. */
private fun ChartData.select(
    shown: Set<Int>,
    index: Int,
): Set<Int> =
    when {
        !shared -> setOf(index)
        index in shown -> (shown - index).ifEmpty { shown }
        else -> shown + index
    }

private const val FINDINGS = """
Lint findings by module:

| Module | Findings |
|---|---|
| feature/chat | 156 |
| core/git | 47 |
| feature/serverlist | 43 |
| core/common | 36 |
| feature/sessionlist | 29 |
| app | 18 |
| acp-bridge, core/model, gateway-client, data/database, e2e | 0 |
"""

private const val LONG_NAMES = """
| Task | Suites | Tests | Failures |
|---|---:|---:|---:|
| `:genui:test` | 2 | 8 | 0 |
| `:core:model:testDebugUnitTest` | 7 | 38 | 0 |
| `:acp-bridge:testDebugUnitTest` | 52 | 405 | 0 |
| `:feature:chat:testDebugUnitTest` | 88 | — | 0 |
"""

private const val WIDE_TABLE = """
| Group | N | Verdict |
|---|---:|---|
| `onDismissThought` | 1 | Legitimate |
| `requestFocus` timing | 3 | Legitimate, but needs proof |
| `allowedCompositionLocals` | 19 | Needs an audit |
"""

private const val DIFFERENT_UNITS = """
| Codec | Encode (ms) | Size (MB) |
|---|---:|---:|
| zstd | 38 | 12.4 |
| gzip | 95 | 14.1 |
| brotli | 410 | 11.2 |
| lz4 | 12 | 19.8 |
"""

private const val BUILDS = """
| Build | main (ms) | branch (ms) |
|---|---:|---:|
| b101 | 182 | — |
| b102 | 175 | 160 |
| b103 | 161 | 149 |
| b104 | 168 | 141 |
| b105 | 159 | 138 |
"""

private const val FENCED_LINE = """
```chart line "p95 latency by build"
| Build | p95 (ms) |
|---|---:|
| b101 | 182 |
| b102 | 175 |
| b103 | 161 |
| b104 | 168 |
```
"""

private const val FENCED_BARS = """
```chart bar "Five largest Kotlin files in feature/chat"
| File | Lines |
| - | - |
| ChatComposer.kt | 1076 |
| MessageBubble.kt | 939 |
| ChatViewModelOfflineQueueTest.kt | 876 |
| ChatViewModel.kt | 835 |
| SessionSwitcherSheet.kt | 783 |
```
"""

@Composable
private fun PreviewReply(markdown: String) {
    val blocks = remember(markdown) { IncrementalMarkdown().apply { update(markdown) }.document.blocks }
    val fences = fencePlacement(blocks, growing = false, endsReply = true)
    val host = MarkdownHost(null, images = null, audio = null, quote = null, reply = null, chips = null, fences)
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
        Surface { MarkdownBlocks(blocks = blocks, host = host, modifier = Modifier.padding(16.dp)) }
    }
}

@Preview(widthDp = 380)
@Composable
internal fun BarsInTablePreview() = PreviewReply(FINDINGS)

@Preview(widthDp = 380, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun BarsInTableDarkPreview() = PreviewReply(FINDINGS)

@Preview(widthDp = 380)
@Composable
internal fun BarsInWideTablePreview() = PreviewReply(WIDE_TABLE)

@Preview(widthDp = 380)
@Composable
internal fun GroupedBarsPreview() = PreviewReply(LONG_NAMES)

@Preview(widthDp = 380)
@Composable
internal fun OneMeasureAtATimePreview() = PreviewReply(DIFFERENT_UNITS)

@Preview(widthDp = 380)
@Composable
internal fun LinesPreview() = PreviewReply(BUILDS)

@Preview(widthDp = 380, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
internal fun LinesDarkPreview() = PreviewReply(BUILDS)

@Preview(widthDp = 380)
@Composable
internal fun FencedLinePreview() = PreviewReply(FENCED_LINE)

@Preview(widthDp = 380)
@Composable
internal fun FencedBarsPreview() = PreviewReply(FENCED_BARS)
