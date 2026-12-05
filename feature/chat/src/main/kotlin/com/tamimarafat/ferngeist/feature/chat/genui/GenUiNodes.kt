package com.tamimarafat.ferngeist.feature.chat.genui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.feature.chat.genui.chart.ChartBlock
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownTheme
import com.tamimarafat.ferngeist.genui.GenUiValue

/** Draws one component; the fence carries what a chart needs from the block it came from. */
internal typealias GenUiDraw = @Composable (GenUiFence, GenUiValue.Component) -> Unit

/** Shared by the table and the renderers that read it, so a rename lands in one place. */
private const val TEXT_PROP = "text"
private const val LABEL_PROP = "label"

/**
 * One row of the renderer's table: the props the renderer reads, and how it draws the component.
 * A row without [draw] is child-only — it only appears inside another component's props, so it can
 * never be the fence's entry.
 */
internal class GenUiRenderer(
    val props: Set<String>,
    val draw: GenUiDraw? = null,
)

/**
 * The one place a component name becomes a renderer. The catalogue is checked against these keys,
 * so a declared component always has a drawing or is explicitly child-only.
 */
internal val genUiRenderers: Map<String, GenUiRenderer> =
    mapOf(
        "Card" to GenUiRenderer(setOf("title", "children")) { fence, component -> GenUiCard(component, fence) },
        "Stack" to
            GenUiRenderer(setOf("children", "direction")) { fence, component ->
                GenUiStack(component, fence)
            },
        "Text" to GenUiRenderer(setOf(TEXT_PROP, "variant")) { _, component -> GenUiText(component) },
        "Metric" to GenUiRenderer(setOf(LABEL_PROP, "value")) { _, component -> GenUiMetric(component) },
        "Tag" to GenUiRenderer(setOf(TEXT_PROP, "color")) { _, component -> GenUiTag(component) },
        "Table" to GenUiRenderer(setOf("columns")) { _, component -> GenUiTable(component) },
        "Chart" to
            GenUiRenderer(setOf("kind", "title", "series", "unit")) { fence, component ->
                ChartBlock(fence.source, component)
            },
        // Table reads its columns directly, so a `Col` never needs a drawing of its own.
        "Col" to GenUiRenderer(setOf(LABEL_PROP, "data")),
    )

/** False for a child-only component: it has no renderer, so it cannot be the fence's entry. */
internal fun GenUiValue.Component.isDrawableRoot(): Boolean = genUiRenderers[type]?.draw != null

@Composable
internal fun GenUiNode(
    value: GenUiValue,
    fence: GenUiFence,
) {
    when (value) {
        is GenUiValue.Component -> {
            val draw = genUiRenderers[value.type]?.draw
            if (draw != null) draw(fence, value)
        }

        is GenUiValue.Arr -> GenUiChildren(value.items, fence)
        is GenUiValue.Str -> GenUiBodyText(value.value)
        is GenUiValue.Num -> GenUiBodyText(value.value.formatNumber())
        GenUiValue.Null, is GenUiValue.Bool, is GenUiValue.Obj -> Unit
    }
}

@Composable
private fun GenUiChildren(
    children: List<GenUiValue>,
    fence: GenUiFence,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        children.forEach { child -> GenUiNode(child, fence) }
    }
}

@Composable
private fun GenUiCard(
    component: GenUiValue.Component,
    fence: GenUiFence,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(
                    color = MarkdownTheme.colors.surfaceMuted.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(14.dp),
                ).border(
                    width = 1.dp,
                    color = MarkdownTheme.colors.borderMuted.copy(alpha = 0.75f),
                    shape = RoundedCornerShape(14.dp),
                ).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        component.text("title")?.let { title ->
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        GenUiChildren(component.children(), fence)
    }
}

@Composable
private fun GenUiStack(
    component: GenUiValue.Component,
    fence: GenUiFence,
) {
    val children = component.children()
    if (component.text("direction") == "row") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            // Equal columns: a row is used for a run of metrics or tags, which read best aligned.
            children.forEach { child ->
                Box(modifier = Modifier.weight(1f)) { GenUiNode(child, fence) }
            }
        }
    } else {
        GenUiChildren(children, fence)
    }
}

@Composable
private fun GenUiText(component: GenUiValue.Component) {
    val text = component.text(TEXT_PROP) ?: return
    Text(
        text = text,
        style =
            if (component.text("variant") == "heading") {
                MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
            } else {
                MaterialTheme.typography.bodyLarge
            },
        color = MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
private fun GenUiMetric(component: GenUiValue.Component) {
    Column {
        component.text(LABEL_PROP)?.let { label ->
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MarkdownTheme.colors.textSecondary,
            )
        }
        component.number("value")?.let { value ->
            Text(
                text = value.formatNumber(),
                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun GenUiTag(component: GenUiValue.Component) {
    val text = component.text(TEXT_PROP) ?: return
    val container =
        when (component.text("color")) {
            "success" -> MaterialTheme.colorScheme.tertiaryContainer
            "warning" -> MaterialTheme.colorScheme.secondaryContainer
            "danger" -> MaterialTheme.colorScheme.errorContainer
            else -> MaterialTheme.colorScheme.surfaceVariant
        }
    val content =
        when (component.text("color")) {
            "success" -> MaterialTheme.colorScheme.onTertiaryContainer
            "warning" -> MaterialTheme.colorScheme.onSecondaryContainer
            "danger" -> MaterialTheme.colorScheme.onErrorContainer
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
    Box(
        modifier =
            Modifier
                .background(container, RoundedCornerShape(percent = 50))
                .padding(horizontal = 10.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = content,
        )
    }
}

@Composable
private fun GenUiTable(component: GenUiValue.Component) {
    val columns = component.components("columns")
    if (columns.isEmpty()) return
    val rows =
        columns.maxOf { column ->
            column.array("data")?.size ?: 0
        }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            columns.forEach { column ->
                GenUiCell(
                    text = column.text(LABEL_PROP).orEmpty(),
                    style =
                        MaterialTheme.typography.labelMedium.copy(
                            color = MarkdownTheme.colors.textSecondary,
                            fontWeight = FontWeight.SemiBold,
                        ),
                )
            }
        }
        HorizontalDivider(color = MarkdownTheme.colors.borderMuted.copy(alpha = 0.75f))
        repeat(rows) { index ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                columns.forEach { column ->
                    val cell = column.array("data")?.getOrNull(index)
                    GenUiCell(
                        text = cell?.displayText().orEmpty(),
                        style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                    )
                }
            }
        }
    }
}

@Composable
private fun RowScope.GenUiCell(
    text: String,
    style: TextStyle,
) {
    Text(
        text = text,
        style = style,
        modifier = Modifier.weight(1f),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun GenUiBodyText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface,
    )
}
