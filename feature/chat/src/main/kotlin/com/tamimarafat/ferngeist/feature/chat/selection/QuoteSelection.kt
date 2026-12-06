package com.tamimarafat.ferngeist.feature.chat.selection

import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.rememberSelectionState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.tamimarafat.ferngeist.feature.chat.R

internal fun quoteDraft(
    draft: String,
    selected: String,
): String {
    val separator = if (draft.isEmpty()) "" else "\n\n"
    return draft + separator + selected.lineSequence().joinToString("\n") { "> $it" } + "\n\n"
}

/** Appends a suggested reply after the draft, with no quote prefix and nothing trailing the text. */
internal fun appendReplyDraft(
    draft: String,
    reply: String,
): String {
    val separator = if (draft.isEmpty()) "" else "\n\n"
    return draft + separator + reply
}

@Composable
internal fun QuoteSelectionContainer(
    quoteSelection: ((String) -> Unit)?,
    content: @Composable () -> Unit,
) {
    val state = rememberSelectionState()
    val label = stringResource(R.string.quote_selection)
    val modifier =
        if (quoteSelection == null) {
            Modifier
        } else {
            Modifier.appendTextContextMenuComponents {
                item(key = "quote", label = label) {
                    val selected = state.selectedTexts.joinToString("\n") { it.text }
                    if (selected.isNotEmpty()) quoteSelection(selected)
                    close()
                }
            }
        }
    SelectionContainer(state = state, modifier = modifier, content = content)
}
