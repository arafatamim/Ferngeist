package com.tamimarafat.ferngeist.feature.chat.openui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.feature.chat.R
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val CHART_HEIGHT = 172.dp
private val CHART_INSET = 16.dp
private val CHART_POINT_TOUCH = 32.dp
private const val BAR_GROUP_FILL = 0.72f
private const val POINT_CENTER = 0.5f
private const val DECIMAL_EPSILON = 1e-9
private const val GRID_LINE_COUNT = 3

private data class ChartPointKey(
    val seriesIndex: Int,
    val pointIndex: Int,
)

private data class PlotPoint(
    val key: ChartPointKey,
    val label: String,
    val value: Double,
    val xFraction: Float,
    val yFraction: Float,
    val barHalfWidthFraction: Float?,
)

private data class ChartStyle(
    val grid: Color,
    val selected: Color,
    val zeroFraction: Float,
)

/** Y-axis range for [series] when it is the set currently visible on screen. */
internal fun chartValueRange(
    series: List<OpenUiSeries>,
    kind: OpenUiChartKind,
): ClosedFloatingPointRange<Double> {
    val values = series.flatMap { item -> item.points.map { it.value } }.filter { it.isFinite() }
    if (values.isEmpty()) return 0.0..1.0
    val low = values.minOrNull() ?: 0.0
    val high = values.maxOrNull() ?: 1.0
    if (kind == OpenUiChartKind.BAR) {
        val min = minOf(0.0, low)
        val max = maxOf(0.0, high)
        return if (min == max) min..(max + 1.0) else min..max
    }
    if (low == high) {
        val pad = if (low == 0.0) 1.0 else abs(low) * 0.1
        return (low - pad)..(high + pad)
    }
    val pad = (high - low) * 0.08
    return (low - pad)..(high + pad)
}

/** Formats a chart value for the inspection caption and the full values list. */
internal fun formatChartValue(
    value: Double,
    unit: String?,
): String {
    val number =
        if (value.isFinite() && abs(value - value.toLong().toDouble()) < DECIMAL_EPSILON) {
            value.toLong().toString()
        } else {
            String.format(Locale.getDefault(), "%.2f", value).trimEnd('0').trimEnd('.')
        }
    return when {
        unit.isNullOrBlank() -> number
        unit == "%" -> "$number$unit"
        else -> "$number $unit"
    }
}

@Composable
internal fun OpenUiChartCard(
    chart: OpenUiComponent.Chart,
    modifier: Modifier = Modifier,
) {
    var visible by remember(chart) { mutableStateOf(chart.series.indices.toSet()) }
    var selected by remember(chart) { mutableStateOf<ChartPointKey?>(null) }
    var showValues by remember(chart) { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val colors =
        remember(scheme) {
            listOf(
                scheme.primary,
                scheme.tertiary,
                scheme.secondary,
                scheme.error,
                scheme.primary.copy(alpha = 0.55f),
                scheme.tertiary.copy(alpha = 0.55f),
            )
        }
    val plotPoints = remember(chart, visible) { chartPlotPoints(chart, visible) }

    Box(modifier = modifier.fillMaxWidth()) {
        ChartCardBody(
            chart = chart,
            colors = colors,
            visible = visible,
            selected = selected,
            points = plotPoints,
            onToggle = { index ->
                val toggled = toggleChartSeries(visible, selected, index)
                visible = toggled.first
                selected = toggled.second
            },
            onSelect = { selected = it },
            onShowValues = { showValues = true },
        )
        if (showValues) {
            ChartValuesDialog(chart = chart, colors = colors, onDismiss = { showValues = false })
        }
    }
}

@Composable
private fun ChartCardBody(
    chart: OpenUiComponent.Chart,
    colors: List<Color>,
    visible: Set<Int>,
    selected: ChartPointKey?,
    points: List<PlotPoint>,
    onToggle: (Int) -> Unit,
    onSelect: (ChartPointKey) -> Unit,
    onShowValues: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (chart.title != null) {
                    Text(
                        text = chart.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                TextButton(onClick = onShowValues) {
                    Text(stringResource(R.string.chat_openui_chart_all_values))
                }
            }
            ChartLegend(chart = chart, visible = visible, colors = colors, onToggle = onToggle)
            if (visible.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(CHART_HEIGHT),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.chat_openui_chart_no_series),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                ChartPlot(
                    chart = chart,
                    points = points,
                    colors = colors,
                    selected = selected,
                    onSelect = onSelect,
                )
                ChartXAxis(chart = chart)
                ChartSelection(chart = chart, selected = selected)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChartLegend(
    chart: OpenUiComponent.Chart,
    visible: Set<Int>,
    colors: List<Color>,
    onToggle: (Int) -> Unit,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        chart.series.forEachIndexed { index, series ->
            FilterChip(
                selected = index in visible,
                onClick = { onToggle(index) },
                label = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier =
                                Modifier
                                    .size(8.dp)
                                    .background(colors[index % colors.size], CircleShape),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(series.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
            )
        }
    }
}

@Composable
private fun ChartPlot(
    chart: OpenUiComponent.Chart,
    points: List<PlotPoint>,
    colors: List<Color>,
    selected: ChartPointKey?,
    onSelect: (ChartPointKey) -> Unit,
) {
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val selectedColor = MaterialTheme.colorScheme.onSurface
    val activeSeries =
        remember(chart, points) {
            chart.series.filterIndexed { index, _ -> points.any { it.key.seriesIndex == index } }
        }
    val range = remember(chart, points) { chartValueRange(activeSeries, chart.kind) }
    val rangeSpan = (range.endInclusive - range.start).takeIf { it > 0.0 } ?: 1.0
    val zeroFraction = ((0.0 - range.start) / rangeSpan).toFloat().coerceIn(0f, 1f)
    val style = ChartStyle(grid = gridColor, selected = selectedColor, zeroFraction = zeroFraction)

    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(CHART_HEIGHT)
                .onSizeChanged { canvasSize = it },
    ) {
        Canvas(modifier = Modifier.fillMaxWidth().height(CHART_HEIGHT)) {
            drawChart(chart, points, colors, selected, style)
        }
        if (canvasSize != IntSize.Zero) {
            ChartPointTargets(
                chart = chart,
                points = points,
                canvasSize = canvasSize,
                onSelect = onSelect,
            )
        }
    }
}

@Composable
private fun ChartPointTargets(
    chart: OpenUiComponent.Chart,
    points: List<PlotPoint>,
    canvasSize: IntSize,
    onSelect: (ChartPointKey) -> Unit,
) {
    val density = LocalDensity.current
    val insetPx = with(density) { CHART_INSET.toPx() }
    val touchPx = with(density) { CHART_POINT_TOUCH.toPx() }
    val plotWidth = (canvasSize.width - insetPx * 2).coerceAtLeast(1f)
    val plotHeight = (canvasSize.height - insetPx * 2).coerceAtLeast(1f)
    points.forEach { point ->
        val x = insetPx + point.xFraction * plotWidth
        val y = insetPx + (1f - point.yFraction) * plotHeight
        val seriesName =
            chart.series
                .getOrNull(point.key.seriesIndex)
                ?.name
                .orEmpty()
        val description =
            stringResource(
                R.string.chat_openui_chart_point,
                seriesName,
                point.label,
                formatChartValue(point.value, chart.unit),
            )
        val offsetX = (x - touchPx / 2).roundToInt()
        val offsetY = (y - touchPx / 2).roundToInt()
        Box(
            modifier =
                Modifier
                    .offset { IntOffset(offsetX, offsetY) }
                    .size(CHART_POINT_TOUCH)
                    .clip(CircleShape)
                    .clickable(role = Role.Button) { onSelect(point.key) }
                    .semantics { contentDescription = description },
        )
    }
}

private fun DrawScope.drawChart(
    chart: OpenUiComponent.Chart,
    points: List<PlotPoint>,
    colors: List<Color>,
    selected: ChartPointKey?,
    style: ChartStyle,
) {
    val inset = CHART_INSET.toPx()
    val plotWidth = (size.width - inset * 2).coerceAtLeast(1f)
    val plotHeight = (size.height - inset * 2).coerceAtLeast(1f)
    repeat(GRID_LINE_COUNT) { line ->
        val y = inset + plotHeight * line / 2f
        drawLine(style.grid, Offset(inset, y), Offset(inset + plotWidth, y), 1.dp.toPx())
    }
    if (chart.kind == OpenUiChartKind.BAR) {
        val zeroY = inset + (1f - style.zeroFraction) * plotHeight
        points.forEach { point ->
            val x = inset + point.xFraction * plotWidth
            val y = inset + (1f - point.yFraction) * plotHeight
            val half = (point.barHalfWidthFraction ?: 0.02f) * plotWidth
            val top = minOf(zeroY, y)
            val height = (maxOf(zeroY, y) - top).coerceAtLeast(1.dp.toPx())
            drawRoundRect(
                color = colors[point.key.seriesIndex % colors.size],
                topLeft = Offset(x - half, top),
                size = Size((half * 2).coerceAtLeast(1f), height),
                cornerRadius = CornerRadius(4.dp.toPx()),
            )
        }
    } else {
        points.groupBy { it.key.seriesIndex }.forEach { (seriesIndex, seriesPoints) ->
            val sorted = seriesPoints.sortedBy { it.key.pointIndex }
            val color = colors[seriesIndex % colors.size]
            if (sorted.size > 1) {
                val path = Path()
                sorted.forEachIndexed { index, point ->
                    val x = inset + point.xFraction * plotWidth
                    val y = inset + (1f - point.yFraction) * plotHeight
                    if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
            }
            sorted.forEach { point ->
                val x = inset + point.xFraction * plotWidth
                val y = inset + (1f - point.yFraction) * plotHeight
                drawCircle(color, 3.5.dp.toPx(), Offset(x, y))
            }
        }
    }
    points.firstOrNull { it.key == selected }?.let { point ->
        val x = inset + point.xFraction * plotWidth
        val y = inset + (1f - point.yFraction) * plotHeight
        drawCircle(style.selected, 7.dp.toPx(), Offset(x, y), style = Stroke(width = 2.dp.toPx()))
    }
}

@Composable
private fun ChartXAxis(chart: OpenUiComponent.Chart) {
    val labels = remember(chart) { chart.axisLabels() }
    if (labels.isEmpty()) return
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = CHART_INSET)) {
        if (labels.size == 1) {
            Text(
                text = labels.first(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            labels.forEachIndexed { index, label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign =
                        when (index) {
                            0 -> TextAlign.Start
                            labels.lastIndex -> TextAlign.End
                            else -> TextAlign.Center
                        },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun ChartSelection(
    chart: OpenUiComponent.Chart,
    selected: ChartPointKey?,
) {
    val point =
        selected?.let { key ->
            chart.series.getOrNull(key.seriesIndex)?.let { series ->
                series.points.getOrNull(key.pointIndex)?.let { series to it }
            }
        }
    if (point == null) {
        Text(
            text = stringResource(R.string.chat_openui_chart_inspect_hint),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val (series, value) = point
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Text(
            text =
                stringResource(
                    R.string.chat_openui_chart_point,
                    series.name,
                    value.label,
                    formatChartValue(value.value, chart.unit),
                ),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun ChartValuesDialog(
    chart: OpenUiComponent.Chart,
    colors: List<Color>,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(chart.title ?: stringResource(R.string.chat_openui_chart_all_values)) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                chart.series.forEachIndexed { index, series ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier =
                                Modifier
                                    .size(8.dp)
                                    .background(colors[index % colors.size], CircleShape),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = series.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    series.points.forEach { point ->
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = point.label,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = formatChartValue(point.value, chart.unit),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.chat_openui_close))
            }
        },
    )
}

private fun chartPlotPoints(
    chart: OpenUiComponent.Chart,
    visible: Set<Int>,
): List<PlotPoint> {
    val active =
        chart.series.mapIndexedNotNull { index, series ->
            index.takeIf { it in visible }?.let { it to series }
        }
    if (active.isEmpty()) return emptyList()
    val range = chartValueRange(active.map { it.second }, chart.kind)
    val span = (range.endInclusive - range.start).takeIf { it > 0.0 } ?: 1.0
    val maxPoints = chart.series.maxOfOrNull { it.points.size }?.coerceAtLeast(1) ?: 1
    val activeCount = active.size.coerceAtLeast(1)
    return active.flatMapIndexed { ordinal, (seriesIndex, series) ->
        series.points.mapIndexed { pointIndex, point ->
            val y = ((point.value - range.start) / span).toFloat().coerceIn(0f, 1f)
            val x: Float
            val halfWidth: Float?
            if (chart.kind == OpenUiChartKind.BAR) {
                val groupCenter = (pointIndex + POINT_CENTER) / maxPoints
                val barWidth = (1f / maxPoints) * BAR_GROUP_FILL / activeCount
                x = groupCenter + (ordinal - (activeCount - 1) / 2f) * barWidth
                halfWidth = barWidth / 2f
            } else {
                x = if (maxPoints == 1) POINT_CENTER else pointIndex.toFloat() / (maxPoints - 1)
                halfWidth = null
            }
            PlotPoint(
                key = ChartPointKey(seriesIndex, pointIndex),
                label = point.label,
                value = point.value,
                xFraction = x.coerceIn(0f, 1f),
                yFraction = y,
                barHalfWidthFraction = halfWidth,
            )
        }
    }
}

private fun OpenUiComponent.Chart.axisLabels(): List<String> {
    val points = series.firstOrNull()?.points.orEmpty()
    return when {
        points.isEmpty() -> emptyList()
        points.size == 1 -> listOf(points.first().label)
        else -> listOf(points.first().label, points[points.size / 2].label, points.last().label)
    }
}

private fun toggleChartSeries(
    visible: Set<Int>,
    selected: ChartPointKey?,
    index: Int,
): Pair<Set<Int>, ChartPointKey?> {
    val next = if (index in visible) visible - index else visible + index
    val nextSelected =
        if (selected != null && selected.seriesIndex == index && index !in next) null else selected
    return next to nextSelected
}
