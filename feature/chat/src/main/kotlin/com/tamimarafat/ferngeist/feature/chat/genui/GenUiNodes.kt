package com.tamimarafat.ferngeist.feature.chat.genui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.feature.chat.genui.chart.ChartBlock
import com.tamimarafat.ferngeist.feature.chat.genui.replies.ReplyChips
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownTheme
import com.tamimarafat.ferngeist.genui.GenUiValue

/** Draws one component; the fence carries what a chart needs from the block it came from. */
internal typealias GenUiDraw = @Composable (GenUiFence, GenUiValue.Component) -> Unit

/** One row of the renderer's table: the props the renderer reads, and how it draws the component. */
internal class GenUiRenderer(
    val props: Set<String>,
    val draw: GenUiDraw,
)

/**
 * The one place a component name becomes a renderer. The catalogue is checked against these keys,
 * so a declared component always has a drawing.
 */
internal val genUiRenderers: Map<String, GenUiRenderer> =
    mapOf(
        "Card" to GenUiRenderer(setOf("title", "children")) { fence, component -> GenUiCard(component, fence) },
        "Text" to GenUiRenderer(setOf("text", "variant")) { _, component -> GenUiText(component) },
        "Chart" to
            GenUiRenderer(setOf("kind", "title", "series", "unit")) { fence, component ->
                ChartBlock(fence.source, component)
            },
        "SuggestedReplies" to
            GenUiRenderer(setOf("options")) { fence, component ->
                // Only a reply that ends with the fence may offer chips; an earlier one stays text.
                if (fence.isFinalBlock) ReplyChips(component)
            },
    )

@Composable
internal fun GenUiNode(
    value: GenUiValue,
    fence: GenUiFence,
) {
    when (value) {
        is GenUiValue.Component -> {
            val draw = genUiRenderers[value.type]?.draw ?: return
            draw(fence, value)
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
private fun GenUiText(component: GenUiValue.Component) {
    val text = component.text("text") ?: return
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
private fun GenUiBodyText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurface,
    )
}
