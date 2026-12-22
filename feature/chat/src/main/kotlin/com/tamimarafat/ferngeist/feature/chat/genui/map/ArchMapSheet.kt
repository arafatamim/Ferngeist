@file:OptIn(ExperimentalMaterial3Api::class)

package com.tamimarafat.ferngeist.feature.chat.genui.map

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.feature.chat.R
import com.tamimarafat.ferngeist.feature.chat.genui.LocalGenUiFileOpener

/**
 * What a node adds to the chip: its full relations both ways, why it matters, and, when the fence
 * supplied a path that passed the shape check, an Open action through the app's one file opener.
 * Without an opener (a file preview host) the action is absent; the note and relations still draw.
 */
@Composable
internal fun ArchMapSheet(
    node: ArchNode,
    outgoing: List<ArchEdge>,
    incoming: List<ArchEdge>,
    labels: Map<String, String>,
    onDismiss: () -> Unit,
) {
    val opener = LocalGenUiFileOpener.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(text = node.label, style = MaterialTheme.typography.titleLarge)
            ArchMapRelationList(stringResource(R.string.arch_map_uses), outgoing, labels, node.id)
            ArchMapRelationList(stringResource(R.string.arch_map_used_by), incoming, labels, node.id)
            Text(
                text = node.note,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            node.path?.let { path ->
                Text(
                    text = path,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (opener != null) ArchMapOpenButton(path = path, opener = opener)
            }
        }
    }
}

@Composable
private fun ArchMapRelationList(
    title: String,
    edges: List<ArchEdge>,
    labels: Map<String, String>,
    nodeId: String,
) {
    if (edges.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
        )
        edges.forEach { edge ->
            Text(text = edge.relationText(nodeId, labels), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ArchMapOpenButton(
    path: String,
    opener: (List<String>, Int?) -> Unit,
) {
    TextButton(
        onClick = { opener(listOf(path), null) },
        modifier = Modifier.heightIn(min = 48.dp),
    ) {
        Text(stringResource(R.string.arch_map_open_file))
    }
}
