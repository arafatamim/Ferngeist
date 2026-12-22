package com.tamimarafat.ferngeist.feature.chat.genui.chart

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberAxisLabelComponent
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.compose.cartesian.data.ColumnCartesianLayerModel
import com.patrykandpatrick.vico.compose.cartesian.data.LineCartesianLayerModel
import com.patrykandpatrick.vico.compose.cartesian.data.columnModel
import com.patrykandpatrick.vico.compose.cartesian.data.lineModel
import com.patrykandpatrick.vico.compose.cartesian.layer.CartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.ColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerController
import com.patrykandpatrick.vico.compose.cartesian.marker.rememberDefaultCartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoZoomState
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.ProvideVicoTheme
import com.patrykandpatrick.vico.compose.common.component.LineComponent
import com.patrykandpatrick.vico.compose.common.component.rememberLineComponent
import com.patrykandpatrick.vico.compose.common.component.rememberShapeComponent
import com.patrykandpatrick.vico.compose.common.component.rememberTextComponent
import com.patrykandpatrick.vico.compose.m3.common.rememberM3VicoTheme
import com.tamimarafat.ferngeist.feature.chat.genui.formatNumber

/** Fixed plot height: the transcript allocates this once per chart, whatever the series count. */
internal val chartHeight = 220.dp

/**
 * A category's share of the plot. It comes from the widest label, so every label keeps its slot:
 * short labels let the chart fit, long ones widen the content and the plot scrolls instead.
 */
private val minCategoryWidth = 48.dp
private val categoryLabelPadding = 16.dp

/** Mirrors Vico's axis-label size: the slot is measured with the style the axis draws with. */
private val axisLabelSize = 12.sp

/**
 * Draws the visible series with Vico: the library owns scaling, axis labels, label placement and
 * horizontal scrolling, so a wide chart pans with the y-axis pinned in place.
 */
@Composable
internal fun ChartVico(
    kind: ChartKind,
    plot: ChartPlot,
    colors: List<Color>,
    description: String,
) {
    val labels = plot.categories
    val modelProducer = remember { CartesianChartModelProducer() }
    LaunchedEffect(kind, plot) { modelProducer.runTransaction { addSeries(kind, plot.series) } }
    val scheme = MaterialTheme.colorScheme
    val axisStyle = TextStyle(color = scheme.onSurfaceVariant, fontSize = axisLabelSize)
    val categoryWidth = rememberCategoryWidth(labels, axisStyle)
    ProvideVicoTheme(
        rememberM3VicoTheme(
            columnCartesianLayerColors = colors,
            lineCartesianLayerColors = colors,
            lineColor = scheme.outlineVariant,
            textColor = scheme.onSurfaceVariant,
        ),
    ) {
        CartesianChartHost(
            chart =
                rememberCartesianChart(
                    rememberVicoLayer(kind, plot, colors, categoryWidth),
                    startAxis = VerticalAxis.rememberStart(valueFormatter = numberFormatter),
                    bottomAxis =
                        HorizontalAxis.rememberBottom(
                            label = rememberAxisLabelComponent(style = axisStyle),
                            valueFormatter = labelFormatter(labels),
                            // Category guidelines read as extra bars; the start-axis grid is enough.
                            guideline = null,
                        ),
                    marker = rememberDefaultCartesianMarker(label = rememberMarkerLabel()),
                    markerController = CartesianMarkerController.rememberToggleOnTap(),
                    getXStep = { _, _, _ -> 1.0 },
                ),
            modelProducer = modelProducer,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(chartHeight)
                    .semantics { contentDescription = description },
            scrollState = rememberVicoScrollState(),
            // Pinch-zoom would fight the transcript's own scrolling and nothing needs it.
            zoomState = rememberVicoZoomState(zoomEnabled = false),
        )
    }
}

private val numberFormatter = CartesianValueFormatter { _, value, _ -> value.formatNumber() }

private fun labelFormatter(labels: List<String>): CartesianValueFormatter =
    CartesianValueFormatter { _, value, _ ->
        labels[value.toInt().coerceIn(0, labels.lastIndex)]
    }

@Composable
private fun rememberCategoryWidth(
    labels: List<String>,
    style: TextStyle,
): Dp {
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(labels, style, textMeasurer, density) {
        val widest = labels.maxOfOrNull { textMeasurer.measure(it, style).size.width } ?: 0
        (with(density) { widest.toDp() } + categoryLabelPadding).coerceAtLeast(minCategoryWidth)
    }
}

@Composable
private fun rememberMarkerLabel() =
    rememberTextComponent(
        style = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.inverseOnSurface),
        background =
            rememberShapeComponent(
                fill = Fill(MaterialTheme.colorScheme.inverseSurface),
                shape = RoundedCornerShape(4.dp),
            ),
    )

/** A fixed category width means long labels ellipsize in their own slot instead of overlapping. */
@Composable
private fun rememberVicoLayer(
    kind: ChartKind,
    plot: ChartPlot,
    colors: List<Color>,
    categoryWidth: Dp,
): CartesianLayer<*> {
    val range = rangeProvider(plot)
    val seriesColors = plot.series.map { colors[it.slot % colors.size] }
    return when (kind) {
        ChartKind.LINE ->
            rememberLineCartesianLayer(
                lineProvider = LineCartesianLayer.LineProvider.series(seriesColors.map { line(it) }),
                pointSpacing = categoryWidth,
                rangeProvider = range,
            )
        ChartKind.BAR -> {
            // Bars keep the old renderer's proportions: one series fills half a category, four a fifth.
            // Dividing by the series count keeps a group's slot at least a label wide, so the plot
            // scrolls instead of thinning out the labels.
            val barWidth = categoryWidth / (plot.series.size + 1)
            rememberColumnCartesianLayer(
                columnProvider = ColumnCartesianLayer.ColumnProvider.series(seriesColors.map { column(it, barWidth) }),
                groupSpacing = barWidth,
                rangeProvider = range,
            )
        }
    }
}

/** Pins x to the full category axis; y stays automatic for whichever series are visible. */
private fun rangeProvider(plot: ChartPlot): CartesianLayerRangeProvider =
    CartesianLayerRangeProvider.fixed(
        minX = 0.0,
        maxX = plot.categories.lastIndex.toDouble(),
        minY = null,
        maxY = null,
    )

@Composable
private fun line(color: Color): LineCartesianLayer.Line =
    LineCartesianLayer.rememberLine(fill = LineCartesianLayer.LineFill.single(Fill(color)))

@Composable
private fun column(
    color: Color,
    width: Dp,
): LineComponent = rememberLineComponent(Fill(color), width)

private fun CartesianChartModelProducer.Transaction.addSeries(
    kind: ChartKind,
    series: List<PlottedSeries>,
) {
    when (kind) {
        ChartKind.LINE -> lineModel { series.forEach { addPointSeries(it) } }
        ChartKind.BAR -> columnModel { series.forEach { addPointSeries(it) } }
    }
}

private fun LineCartesianLayerModel.BuilderScope.addPointSeries(line: PlottedSeries) {
    series(line.x, line.y)
}

private fun ColumnCartesianLayerModel.BuilderScope.addPointSeries(line: PlottedSeries) {
    series(line.x, line.y)
}
