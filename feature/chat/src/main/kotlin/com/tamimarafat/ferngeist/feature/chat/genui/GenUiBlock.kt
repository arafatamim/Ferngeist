package com.tamimarafat.ferngeist.feature.chat.genui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.tamimarafat.ferngeist.feature.chat.genui.replies.LocalReplyDraft
import com.tamimarafat.ferngeist.feature.chat.markdown.BlockReveal
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownTheme
import com.tamimarafat.ferngeist.feature.chat.markdown.rememberAtomicRevealAlpha
import com.tamimarafat.ferngeist.genui.GenUiInterpreter
import com.tamimarafat.ferngeist.genui.GenUiSnapshot

/**
 * Renders a `openui` fence as native Composables instead of syntax-highlighted source.
 *
 * Each chunk re-interprets the fence's whole text, so the card grows with the stream rather than
 * appearing when the fence closes (`spec/language.md` §4). A block that has nothing to draw yet
 * shows one quiet line; a spec the catalogue rejects shows what was rejected, never an error card
 * in the middle of a reply. A fence the turn ended without closing is final too: it is interpreted
 * as finished, so a truncated reply cannot say "Building a view..." forever.
 */
@Composable
internal fun GenUiBlock(
    source: String,
    closed: Boolean,
    reveal: BlockReveal?,
    streaming: Boolean,
    onReply: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    isFinalBlock: Boolean = false,
) {
    val interpreter = remember { GenUiInterpreter(ChatGenUiLibrary.library) }
    // The message's flag, not the run's reveal: a reopened reply keeps a settled run with no
    // reveal while new text streams in, so the reveal cannot answer "is the turn over".
    val finished = closed || !streaming
    val snapshot = remember(source, finished) { interpreter.update(source, finished) }
    val root = snapshot.root
    // A card is drawn whole, like a table: only its arrival fades, never a prefix of it.
    val alpha = rememberAtomicRevealAlpha(reveal)
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .graphicsLayer { this.alpha = alpha.value },
    ) {
        CompositionLocalProvider(LocalReplyDraft provides onReply) {
            when {
                root != null -> GenUiNode(root, GenUiFence(source, isFinalBlock && !streaming))
                !finished && snapshot.incomplete -> GenUiHint("Building a view...")
                else -> GenUiHint(snapshot.unrenderedReason())
            }
        }
    }
}

/** Every component the renderer knows: the table's key set. */
internal val renderedComponents: Set<String> = genUiRenderers.keys

@Composable
private fun GenUiHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MarkdownTheme.colors.textSecondary,
    )
}

private fun GenUiSnapshot.unrenderedReason(): String =
    errors
        .map { error -> error.code.wireName }
        .distinct()
        .joinToString(", ")
        .ifEmpty { "nothing to draw" }
