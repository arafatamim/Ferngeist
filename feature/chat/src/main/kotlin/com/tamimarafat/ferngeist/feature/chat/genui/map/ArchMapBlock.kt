package com.tamimarafat.ferngeist.feature.chat.genui.map

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue

private const val ARCH_MAP_LOG_TAG = "FerngeistArchMap"

/**
 * Draws an `ArchMap` as a layered outline: one wrapping row of 48dp node chips per layer, each
 * chip's outgoing relations under its label, and a sheet on tap. An invalid or over-limit map
 * draws nothing at all — the reply's text already carries the relations.
 */
@Composable
internal fun ArchMapBlock(
    title: String,
    nodes: List<OpenUIValue>,
    edges: List<OpenUIValue>,
    modifier: Modifier = Modifier,
) {
    val parse = remember(title, nodes, edges) { parseArchMap(title, nodes, edges) }
    SideEffect(parse) { Log.i(ARCH_MAP_LOG_TAG, parse.logOutcome) }
    when (parse) {
        is ArchMapParse.Valid -> ArchMapOutline(parse.map, modifier)
        is ArchMapParse.Invalid -> Unit
    }
}

@Composable
private fun ArchMapOutline(
    map: ArchMapData,
    modifier: Modifier = Modifier,
) {
    val layout = remember(map) { layoutArchMap(map.nodes, map.edges) }
    var selected by remember(map) { mutableStateOf<ArchNode?>(null) }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = map.title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurface,
        )
        layout.layers.forEachIndexed { index, layer ->
            if (index > 0) ArchMapLayerConnector()
            ArchMapLayer(
                layer = layer,
                outgoing = layout.outgoing,
                labels = layout.labels,
                onNodeClick = { selected = it },
            )
        }
    }
    selected?.let { node ->
        ArchMapSheet(
            node = node,
            outgoing = layout.outgoing[node.id].orEmpty(),
            incoming = layout.incoming[node.id].orEmpty(),
            labels = layout.labels,
            onDismiss = { selected = null },
        )
    }
}

/** Layers read top to bottom; the arrow is decoration, the relations are in the chips. */
@Composable
private fun ArchMapLayerConnector() {
    Text(
        text = "↓",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 2.dp).clearAndSetSemantics {},
    )
}

@Composable
private fun ArchMapLayer(
    layer: List<ArchNode>,
    outgoing: Map<String, List<ArchEdge>>,
    labels: Map<String, String>,
    onNodeClick: (ArchNode) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        layer.forEach { node ->
            ArchMapNodeChip(
                node = node,
                outgoing = outgoing[node.id].orEmpty(),
                labels = labels,
                onClick = onNodeClick,
            )
        }
    }
}

/**
 * One tappable node. The `Surface` merges its label and relation line into one button node, which
 * is what TalkBack reads; the sheet holds the full relations and the note.
 */
@Composable
private fun ArchMapNodeChip(
    node: ArchNode,
    outgoing: List<ArchEdge>,
    labels: Map<String, String>,
    onClick: (ArchNode) -> Unit,
) {
    Surface(
        onClick = { onClick(node) },
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier.heightIn(min = 48.dp).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = node.label,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (outgoing.isNotEmpty()) {
                Text(
                    text = outgoing.map { it.relationText(node.id, labels) }.joinToString(", "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun previewNode(
    id: String,
    label: String,
    note: String,
    path: String? = null,
): OpenUIValue =
    OpenUIObject(
        listOfNotNull(
            "id" to OpenUIValue.of(id),
            "label" to OpenUIValue.of(label),
            "note" to OpenUIValue.of(note),
            path?.let { "path" to OpenUIValue.of(it) },
        ),
    )

private fun previewEdge(
    from: String,
    to: String,
    label: String? = null,
): OpenUIValue =
    OpenUIObject(
        listOfNotNull(
            "from" to OpenUIValue.of(from),
            "to" to OpenUIValue.of(to),
            label?.let { "label" to OpenUIValue.of(it) },
        ),
    )

private val previewNodes =
    listOf(
        previewNode("app", "app", "hosts the new checkout", "app/build.gradle.kts"),
        previewNode("chat", "feature/chat", "owns the new checkout sheet"),
        previewNode("bridge", "acp-bridge", "carries the new event"),
    )

private val previewEdges =
    listOf(
        previewEdge("app", "chat", "hosts"),
        previewEdge("chat", "bridge", "calls"),
    )

private val previewCycleNodes =
    listOf(
        previewNode("composer", "chat composer", "sends the prompt"),
        previewNode("vm", "ChatViewModel", "reduces the turn"),
        previewNode("acp", "acp-bridge", "speaks ACP to the agent"),
        previewNode("gateway", "gateway-client", "relays a remote session"),
        previewNode("room", "data/database", "stores the transcript"),
        previewNode("git", "core/git", "reads the workspace"),
        previewNode("common", "core/common", "shares the UI atoms"),
        previewNode("app", "app", "wires the modules together"),
    )

private val previewCycleEdges =
    listOf(
        previewEdge("composer", "vm", "sends"),
        previewEdge("vm", "acp", "calls"),
        previewEdge("acp", "gateway"),
        previewEdge("vm", "room", "saves"),
        previewEdge("vm", "git", "reads"),
        previewEdge("git", "common"),
        previewEdge("app", "composer", "hosts"),
        previewEdge("acp", "vm", "cycles back"),
    )

@Preview(widthDp = 360)
@Composable
internal fun ArchMapPreview() {
    MaterialTheme {
        ArchMapBlock(title = "Checkout change", nodes = previewNodes, edges = previewEdges)
    }
}

@Preview(widthDp = 360, heightDp = 1200, fontScale = 2f)
@Composable
internal fun ArchMapCyclePreview() {
    MaterialTheme {
        ArchMapBlock(title = "Chat prompt path", nodes = previewCycleNodes, edges = previewCycleEdges)
    }
}
