package com.tamimarafat.ferngeist.feature.chat.chart

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * Horizontal bars from zero, one group per label. The label sits above its bars: file, test and
 * rule names are often wider than any column beside them could be.
 */
@Composable
internal fun ChartBars(
    labels: List<String>,
    drawn: List<ColoredMeasure>,
    modifier: Modifier = Modifier,
) {
    val peak = remember(drawn) { drawn.maxOf { item -> item.measure.values.maxOf { it ?: 0.0 } } }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { row, label ->
            Column(
                modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(text = label, style = MaterialTheme.typography.bodySmall)
                drawn.forEach { (measure, color) ->
                    Bar(
                        text = measure.texts[row].ifEmpty { "–" },
                        fraction = if (peak > 0) ((measure.values[row] ?: 0.0) / peak).toFloat() else 0f,
                        color = color,
                    )
                }
            }
        }
    }
}

@Composable
private fun Bar(
    text: String,
    fraction: Float,
    color: Color,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The longest bar stops short of the edge, so every value fits after its bar at one scale.
        if (fraction > 0) {
            Box(
                Modifier
                    .fillMaxWidth(fraction * MAX_BAR_WIDTH)
                    .height(10.dp)
                    .background(color, RoundedCornerShape(3.dp)),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

private const val MAX_BAR_WIDTH = 0.8f
