package com.tamimarafat.ferngeist.feature.chat.openui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.feature.chat.R
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownHost

/**
 * The outline of modules a change touches. Each row lists its relations and expands on tap to
 * show why the module matters and, when a workspace reader is available, open its file.
 */
@Composable
internal fun OpenUiArchitectureCard(
    architecture: OpenUiComponent.Architecture,
    host: MarkdownHost,
    modifier: Modifier = Modifier,
) {
    var expandedId by remember(architecture) { mutableStateOf<String?>(null) }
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
            architecture.title?.let { title ->
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            architecture.modules.forEachIndexed { index, module ->
                ArchitectureModuleRow(
                    index = index,
                    module = module,
                    relations =
                        architectureRelationSummaries(architecture.relations, architecture.modules, module.id),
                    expanded = expandedId == module.id,
                    openFile = host.openFile,
                    onToggle = { expandedId = if (expandedId == module.id) null else module.id },
                )
            }
        }
    }
}

@Composable
private fun ArchitectureModuleRow(
    index: Int,
    module: OpenUiModule,
    relations: List<String>,
    expanded: Boolean,
    openFile: ((String, Int?) -> Unit)?,
    onToggle: () -> Unit,
) {
    Surface(
        onClick = onToggle,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color =
            if (expanded) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.45f)
            },
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            ArchitectureModuleHeader(index = index, module = module, expanded = expanded)
            if (relations.isNotEmpty()) {
                Text(
                    text = relations.joinToString("  ·  "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (expanded) {
                ArchitectureModuleDetails(module = module, openFile = openFile)
            }
        }
    }
}

@Composable
private fun ArchitectureModuleHeader(
    index: Int,
    module: OpenUiModule,
    expanded: Boolean,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "${index + 1}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = module.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            module.file?.let { file ->
                Text(
                    text = file,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ArchitectureModuleDetails(
    module: OpenUiModule,
    openFile: ((String, Int?) -> Unit)?,
) {
    Column(modifier = Modifier.padding(top = 8.dp)) {
        module.why?.let { why ->
            Text(
                text = why,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (module.file != null && openFile != null) {
            TextButton(onClick = { openFile(module.file, module.line) }) {
                Text(stringResource(R.string.chat_openui_open_file))
            }
        }
    }
}

/** Human-readable relation lines for one module, naming the other end and the relation label. */
internal fun architectureRelationSummaries(
    relations: List<OpenUiRelation>,
    modules: List<OpenUiModule>,
    moduleId: String,
): List<String> {
    val names = modules.associate { it.id to it.name }
    val outgoing =
        relations.filter { it.from == moduleId }.map { relation ->
            val target = names[relation.to] ?: relation.to
            relation.label?.let { "$it → $target" } ?: "→ $target"
        }
    val incoming =
        relations.filter { it.to == moduleId }.map { relation ->
            val source = names[relation.from] ?: relation.from
            "$source → ${relation.label ?: "uses"}"
        }
    return (outgoing + incoming).distinct()
}
