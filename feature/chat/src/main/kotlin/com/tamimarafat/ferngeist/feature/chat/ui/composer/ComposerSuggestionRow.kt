package com.tamimarafat.ferngeist.feature.chat.ui.composer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.core.common.ui.edgeFadeMask
import com.tamimarafat.ferngeist.core.model.ChatCommand
import com.tamimarafat.ferngeist.feature.chat.recentCommands
import com.tamimarafat.ferngeist.feature.chat.ui.composer.search.FUZZY_RANK
import com.tamimarafat.ferngeist.feature.chat.ui.composer.search.SearchField
import com.tamimarafat.ferngeist.feature.chat.ui.composer.search.searchKey

internal const val MAX_COMPOSER_SUGGESTIONS = 8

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

            else -> {
                false
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ComposerSuggestionRow(
    state: ComposerSuggestionState,
    onSelect: (String, Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val visible = state.visible
    val visibility = remember { MutableTransitionState(false) }
    visibility.targetState = visible
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visibleState = visibility,
        modifier = modifier,
        enter =
            expandVertically(motion.fastSpatialSpec(), expandFrom = Alignment.Bottom) +
                fadeIn(motion.fastEffectsSpec()),
        exit =
            shrinkVertically(motion.fastSpatialSpec(), shrinkTowards = Alignment.Bottom) +
                fadeOut(motion.fastEffectsSpec()),
    ) {
        var lastVisible by remember { mutableStateOf(state) }
        SideEffect { if (visible) lastVisible = state }
        ComposerSuggestionChips(if (visible) state else lastVisible, visible, onSelect)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ComposerSuggestionChips(
    state: ComposerSuggestionState,
    interactive: Boolean,
    onSelect: (String, Int?) -> Unit,
) {
    val listState = rememberLazyListState()
    val selectedIndex = state.selected
    LaunchedEffect(state, selectedIndex, interactive) {
        val selectedValue = state.suggestions.getOrNull(selectedIndex)?.value
        val offscreen = listState.layoutInfo.visibleItemsInfo.none { it.key == selectedValue }
        if (interactive && selectedValue != null && offscreen) {
            listState.animateScrollToItem(selectedIndex)
        }
    }
    val placement = MaterialTheme.motionScheme.fastSpatialSpec<IntOffset>()
    val colors = MaterialTheme.colorScheme
    val defaultColors =
        SuggestionChipDefaults.suggestionChipColors(
            containerColor = colors.secondaryContainer,
            labelColor = colors.onSecondaryContainer,
            disabledContainerColor = colors.secondaryContainer,
            disabledLabelColor = colors.onSecondaryContainer,
        )
    val highlightedColors =
        SuggestionChipDefaults.suggestionChipColors(
            containerColor = colors.primary,
            labelColor = colors.onPrimary,
            disabledContainerColor = colors.primary,
            disabledLabelColor = colors.onPrimary,
        )
    LazyRow(
        state = listState,
        modifier =
            Modifier
                .fillMaxWidth()
                .edgeFadeMask(listState = listState, orientation = Orientation.Horizontal)
                .padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(state.suggestions, key = { _, suggestion -> suggestion.value }) { index, suggestion ->
            val highlighted = index == selectedIndex
            val requester = remember { BringIntoViewRequester() }
            LaunchedEffect(state, highlighted, interactive) {
                if (highlighted && interactive) requester.bringIntoView()
            }
            SuggestionChip(
                onClick = { state.select(index, onSelect) },
                label = { Text(suggestion.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                enabled = interactive,
                shape = CircleShape,
                border = null,
                colors = if (highlighted) highlightedColors else defaultColors,
                modifier =
                    Modifier
                        .animateItem(fadeInSpec = null, placementSpec = placement, fadeOutSpec = null)
                        .widthIn(max = suggestion.maxWidth)
                        .bringIntoViewRequester(requester)
                        .semantics { selected = highlighted },
            )
        }
    }
}

internal fun commandSuggestions(
    commands: List<ChatCommand>,
    query: String,
    recentNames: List<String>,
): List<ComposerSuggestion> {
    val names = (commands.recentCommands(recentNames) + commands).map(ChatCommand::name).distinct()
    return matchingSuggestions(names, query).take(MAX_COMPOSER_SUGGESTIONS).map { name ->
        val command = commands.first { it.name == name }
        ComposerSuggestion(name, command.inputHint?.let { "$name [$it]" } ?: name)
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
): List<String> {
    if (query.isEmpty()) return paths
    val fuzzyQuery = query.searchKey()
    val matches =
        paths.mapNotNull { path ->
            val rank =
                when {
                    path.equals(query, ignoreCase = true) -> 0
                    path.startsWith(query, ignoreCase = true) -> 1
                    path.contains(query, ignoreCase = true) -> 2
                    fuzzyQuery.isNotEmpty() -> SearchField(path).fuzzyGaps(fuzzyQuery)?.plus(FUZZY_RANK)
                    else -> null
                }
            rank?.let { path to it }
        }
    return matches.sortedBy { it.second }.map { it.first }
}

internal fun moveSuggestionSelection(
    selected: Int,
    delta: Int,
    count: Int,
): Int = (selected + delta).coerceIn(0, (count - 1).coerceAtLeast(0))
