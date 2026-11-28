package com.tamimarafat.ferngeist.feature.chat.ui.composer

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.core.common.ui.edgeFadeMask

internal data class ComposerSuggestion(
    val value: String,
    val label: String,
    val maxWidth: Dp = 240.dp,
)

internal class ComposerSuggestionState(
    val start: Int?,
    val suggestions: List<ComposerSuggestion>,
    expanded: Boolean,
) {
    var visible by mutableStateOf(expanded && start != null && suggestions.isNotEmpty())
    var selected by mutableIntStateOf(0)

    fun inlineHint(
        text: CharSequence,
        selection: TextRange,
    ): String? {
        if (!visible || !selection.collapsed || selection.end != text.length) return null
        val trigger = start?.takeIf { it in text.indices } ?: return null
        val first = suggestions.firstOrNull() ?: return null
        val query = text.subSequence(trigger + 1, selection.end).toString()
        val label = if (text[trigger] == '/') first.value else first.label
        return when {
            label.startsWith(query, ignoreCase = true) -> label.drop(query.length)
            first.value.startsWith(query, ignoreCase = true) -> first.value.drop(query.length)
            else -> " [$label]"
        }.ifEmpty { null }
    }

    fun select(
        index: Int,
        onSelect: (String, Int?) -> Unit,
    ) {
        if (!visible) return
        visible = false
        onSelect(suggestions[index].value, start)
    }

    fun onKey(
        event: KeyEvent,
        onSelect: (String, Int?) -> Unit,
    ): Boolean {
        if (!visible || event.type != KeyEventType.KeyDown) return false
        if (event.isCtrlPressed || event.isMetaPressed) return false
        if (event.isAltPressed || event.isShiftPressed) return false
        return when (event.key) {
            Key.DirectionDown -> {
                selected = moveSuggestionSelection(selected, 1, suggestions.size)
                true
            }
            Key.DirectionUp -> {
                selected = moveSuggestionSelection(selected, -1, suggestions.size)
                true
            }
            Key.Enter, Key.NumPadEnter, Key.Tab -> {
                select(selected, onSelect)
                true
            }
            Key.Escape -> {
                visible = false
                true
            }
            else -> false
        }
    }
}

@Composable
internal fun ComposerSuggestionRow(
    state: ComposerSuggestionState,
    onSelect: (String, Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.visible) return

    val scrollState = key(state) { rememberScrollState() }
    val colors = MaterialTheme.colorScheme
    val defaultColors =
        SuggestionChipDefaults.suggestionChipColors(
            containerColor = colors.secondaryContainer,
            labelColor = colors.onSecondaryContainer,
        )
    val highlightedColors =
        SuggestionChipDefaults.suggestionChipColors(
            containerColor = colors.primary,
            labelColor = colors.onPrimary,
        )
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .edgeFadeMask(scrollState = scrollState, orientation = Orientation.Horizontal)
                .horizontalScroll(scrollState)
                .padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        state.suggestions.forEachIndexed { index, suggestion ->
            key(suggestion.value) {
                val highlighted = index == state.selected
                val requester = remember { BringIntoViewRequester() }
                LaunchedEffect(state, highlighted) {
                    if (highlighted) requester.bringIntoView()
                }
                SuggestionChip(
                    onClick = { state.select(index, onSelect) },
                    label = { Text(suggestion.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    shape = CircleShape,
                    border = null,
                    colors = if (highlighted) highlightedColors else defaultColors,
                    modifier =
                        Modifier
                            .widthIn(max = suggestion.maxWidth)
                            .bringIntoViewRequester(requester)
                            .semantics { selected = highlighted },
                )
            }
        }
    }
}

internal fun fileMentionSuggestions(paths: List<String>): List<ComposerSuggestion> {
    val nameCounts = paths.groupingBy { it.substringAfterLast('/') }.eachCount()
    return paths.map { path ->
        val name = path.substringAfterLast('/')
        if (nameCounts.getValue(name) > 1) {
            // Keep every directory segment visible by letting the path scroll with the row.
            ComposerSuggestion(path, path, maxWidth = Dp.Unspecified)
        } else {
            ComposerSuggestion(path, name)
        }
    }
}

internal fun matchingSuggestions(
    paths: List<String>,
    query: String,
): List<String> =
    paths.filter { path ->
        var index = 0
        path.forEach { character ->
            if (index < query.length && character.equals(query[index], ignoreCase = true)) index++
        }
        index == query.length
    }

internal fun moveSuggestionSelection(
    selected: Int,
    delta: Int,
    count: Int,
): Int = (selected + delta).coerceIn(0, (count - 1).coerceAtLeast(0))
