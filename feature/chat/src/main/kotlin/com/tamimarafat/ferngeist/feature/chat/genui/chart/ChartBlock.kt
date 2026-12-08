@file:OptIn(ExperimentalMaterial3Api::class)

package com.tamimarafat.ferngeist.feature.chat.genui.chart

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.feature.chat.R
import com.tamimarafat.ferngeist.feature.chat.genui.formatNumber

private const val CHART_LOG_TAG = "FerngeistChart"

/**
 * Draws a `Chart` component: fixed height, tap-only. An invalid or over-limit chart draws nothing
 * at all — the reply's text already carries the numbers, so a fallback would only add noise.
 */
@Composable
internal fun ChartBlock(
    source: String,
    kind: ChartKind,
    title: String,
    series: List<ChartSeries>,
    unit: String?,
    modifier: Modifier = Modifier,
) {
    val parse = remember(source, kind, title, series, unit) { parseChart(source, kind, title, series, unit) }
    SideEffect(parse) { Log.i(CHART_LOG_TAG, parse.logOutcome) }
    when (parse) {
        is ChartParse.Valid -> ChartStateful(parse.chart, modifier)
        is ChartParse.Invalid -> Unit
    }
}

@Composable
private fun ChartStateful(
    chart: ChartData,
    modifier: Modifier = Modifier,
) {
    val legendKey = chart.legendKey
    // Saves the mask with its legend because rememberSaveable restores by position alone: a mask
    // chosen for one chart would otherwise land on whatever chart holds the slot after a reload.
    // A mask saved for another chart, or one too wide for this one, restores as all series visible.
    val saver =
        listSaver<Int, Any>(
            save = { mask -> listOf(legendKey, mask) },
            restore = { saved ->
                val mask = saved.getOrNull(1) as? Int
                mask?.takeIf { saved[0] == legendKey && it in 0..chart.initialMask } ?: chart.initialMask
            },
        )
    // The input resets the mask when the chart at this slot changes; the saver also checks it on
    // restoration, which ignores inputs.
    var visibleMask by rememberSaveable(legendKey, stateSaver = saver) {
        mutableIntStateOf(chart.initialMask)
    }
    var detail by remember { mutableStateOf<ChartDetail?>(null) }
    val visible = chart.visibleSeries(visibleMask)
    ChartBody(
        chart = chart,
        visibleMask = visibleMask,
        onToggle = { index -> visibleMask = visibleMask xor (1 shl index) },
        onShowValues = { detail = ChartDetail(chart.title, chart.unit, visible) },
        modifier = modifier,
    )
    detail?.let { ChartDetailSheet(detail = it, onDismiss = { detail = null }) }
}

/**
 * What a saved mask belongs to: the legend the reader toggled. A mask only names series, so a chart
 * whose legend did not change is the same chart to the reader, whatever its points say.
 *
 * shortcut: two charts sharing a legend are one identity, told apart only by their position in the
 * turn; upgrade if a mask ever has to distinguish charts beyond their legend.
 */
private val ChartData.legendKey: String
    get() = listOf(kind.name, title).plus(series.map { it.name }).joinToString("|")

@Composable
private fun ChartBody(
    chart: ChartData,
    visibleMask: Int,
    onToggle: (Int) -> Unit,
    onShowValues: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = chartSeriesColors()
    val chartDescription = stringResource(R.string.chart_canvas_description, chart.title)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = chart.title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
        )
        ChartLegend(series = chart.series, visibleMask = visibleMask, colors = colors, onToggle = onToggle)
        val visible = chart.visibleSeries(visibleMask)
        if (visible.isEmpty()) {
            Text(
                text = stringResource(R.string.chart_no_visible_series),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            ChartVico(
                kind = chart.kind,
                series = visible,
                colors = colors,
                description = chartDescription,
            )
        }
        ChartValuesButton(onClick = onShowValues)
    }
}

@Composable
private fun ChartLegend(
    series: List<ChartSeries>,
    visibleMask: Int,
    colors: List<Color>,
    onToggle: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        series.forEachIndexed { index, line ->
            val selected = visibleMask and (1 shl index) != 0
            val description =
                stringResource(
                    if (selected) R.string.chart_hide_series else R.string.chart_show_series,
                    line.name,
                )
            FilterChip(
                selected = selected,
                onClick = { onToggle(index) },
                label = { Text(line.name) },
                leadingIcon = {
                    Box(Modifier.size(10.dp).background(colors[index % colors.size], CircleShape))
                },
                modifier =
                    Modifier
                        .heightIn(min = 48.dp)
                        .semantics { contentDescription = description },
            )
        }
    }
}

@Composable
private fun ChartValuesButton(onClick: () -> Unit) {
    val description = stringResource(R.string.chart_values_description)
    TextButton(
        onClick = onClick,
        modifier =
            Modifier
                .heightIn(min = 48.dp)
                .semantics { contentDescription = description },
    ) {
        Text(stringResource(R.string.chart_values))
    }
}

private data class ChartDetail(
    val title: String,
    val unit: String?,
    val series: List<ChartSeries>,
)

@Composable
private fun ChartDetailSheet(
    detail: ChartDetail,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = detail.title, style = MaterialTheme.typography.titleLarge)
            Text(text = stringResource(R.string.chart_all_values), style = MaterialTheme.typography.titleMedium)
            ChartValueList(detail)
        }
    }
}

@Composable
private fun ChartValueList(detail: ChartDetail) {
    val unit = detail.unit
    detail.series.forEach { line ->
        Text(
            text = line.name,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
        )
        line.points.forEach { point ->
            Text(
                text =
                    if (unit == null) {
                        stringResource(R.string.chart_value, point.label, point.value.formatNumber())
                    } else {
                        stringResource(R.string.chart_value_with_unit, point.label, point.value.formatNumber(), unit)
                    },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
@ReadOnlyComposable
private fun chartSeriesColors(): List<Color> =
    with(MaterialTheme.colorScheme) {
        listOf(primary, tertiary, secondary, error)
    }

private val previewChart =
    ChartData(
        kind = ChartKind.LINE,
        title = "Latency (ms)",
        series =
            listOf(
                ChartSeries(
                    "p50",
                    listOf(ChartPoint("Mon", 120.0), ChartPoint("Tue", 96.0), ChartPoint("Wed", 104.0)),
                ),
                ChartSeries(
                    "p95",
                    listOf(ChartPoint("Mon", 240.0), ChartPoint("Tue", 210.0), ChartPoint("Wed", 228.0)),
                ),
            ),
        unit = "ms",
    )

@Preview(widthDp = 360)
@Composable
internal fun ChartLinePreview() {
    MaterialTheme {
        ChartBody(
            chart = previewChart,
            visibleMask = previewChart.initialMask,
            onToggle = {},
            onShowValues = {},
        )
    }
}

@Preview(widthDp = 360)
@Composable
internal fun ChartBarPreview() {
    MaterialTheme {
        ChartBody(
            chart = previewChart.copy(kind = ChartKind.BAR),
            visibleMask = previewChart.initialMask,
            onToggle = {},
            onShowValues = {},
        )
    }
}

private val previewLongLabelChart =
    ChartData(
        kind = ChartKind.LINE,
        title = "Lines changed",
        series =
            listOf(
                ChartSeries(
                    "lines",
                    listOf(
                        ChartPoint("ChatComposer.kt", 180.0),
                        ChartPoint("MessageBubble.kt", 120.0),
                        ChartPoint("ChatViewModelOfflineQueueTest.kt", 90.0),
                        ChartPoint("SessionSwitcherSheet.kt", 150.0),
                        ChartPoint("ChartVico.kt", 210.0),
                        ChartPoint("MarkdownTable.kt", 60.0),
                    ),
                ),
            ),
        unit = null,
    )

@Preview(widthDp = 360)
@Composable
internal fun ChartLongLabelsPreview() {
    MaterialTheme {
        ChartBody(
            chart = previewLongLabelChart,
            visibleMask = previewLongLabelChart.initialMask,
            onToggle = {},
            onShowValues = {},
        )
    }
}

private val previewLongLabelBarChart =
    ChartData(
        kind = ChartKind.BAR,
        title = "Lines changed",
        series =
            listOf(
                ChartSeries(
                    "lines",
                    listOf(
                        ChartPoint("ChatComposer.kt", 1075.0),
                        ChartPoint("MessageBubble.kt", 912.0),
                        ChartPoint("ChatViewModelOfflineQueueTest.kt", 837.0),
                        ChartPoint("SessionSwitcherSheet.kt", 781.0),
                        ChartPoint("MarkdownBlocks.kt", 642.0),
                    ),
                ),
            ),
        unit = null,
    )

@Preview(widthDp = 360)
@Composable
internal fun ChartLongLabelsBarPreview() {
    MaterialTheme {
        ChartBody(
            chart = previewLongLabelBarChart,
            visibleMask = previewLongLabelBarChart.initialMask,
            onToggle = {},
            onShowValues = {},
        )
    }
}

@Preview(widthDp = 360)
@Composable
internal fun ChartSeriesOffPreview() {
    MaterialTheme {
        ChartBody(chart = previewChart, visibleMask = 0b01, onToggle = {}, onShowValues = {})
    }
}

@Preview(widthDp = 360)
@Composable
internal fun ChartAllSeriesHiddenPreview() {
    MaterialTheme {
        ChartBody(chart = previewChart, visibleMask = 0, onToggle = {}, onShowValues = {})
    }
}

@Preview(widthDp = 360)
@Composable
internal fun ChartInvalidPreview() {
    MaterialTheme {
        Column {
            Text(stringResource(R.string.chart_invalid_preview_note))
            ChartBlock(
                source = "",
                kind = ChartKind.LINE,
                title = "",
                series = emptyList(),
                unit = null,
            )
        }
    }
}
