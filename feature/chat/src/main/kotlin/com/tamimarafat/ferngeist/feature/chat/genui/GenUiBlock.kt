package com.tamimarafat.ferngeist.feature.chat.genui

import android.util.Log
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.openui.compose.LocalOpenUITextStyle
import com.openui.compose.OpenUIView
import com.openui.lang.OpenUIError
import com.tamimarafat.ferngeist.feature.chat.genui.replies.LocalReplyDraft
import com.tamimarafat.ferngeist.feature.chat.markdown.BlockReveal
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownTheme
import com.tamimarafat.ferngeist.feature.chat.markdown.rememberAtomicRevealAlpha

/** The app's one file opener; null where the surface has no gateway workspace to read from. */
internal val LocalGenUiFileOpener = staticCompositionLocalOf<((List<String>, Int?) -> Unit)?> { null }

private const val GENUI_LOG_TAG = "FerngeistGenUi"

/**
 * Renders a `openui` fence as native Composables instead of syntax-highlighted source.
 *
 * The whole fence text is passed on each chunk, so the card grows with the stream rather than
 * appearing when the fence closes (`spec/language.md` §4). A block draws whole, like a table: only
 * its arrival fades, never a prefix of it. A fence the turn ended without closing is final too, so a
 * truncated reply reports what it could not draw instead of claiming to build forever.
 */
@Composable
internal fun GenUiBlock(
    source: String,
    closed: Boolean,
    reveal: BlockReveal?,
    streaming: Boolean,
    modifier: Modifier = Modifier,
    isFinalBlock: Boolean = false,
    onReply: ((String) -> Unit)? = null,
    onOpenFile: ((List<String>, Int?) -> Unit)? = null,
) {
    // The message's flag, not the run's reveal: a reopened reply keeps a settled run with no
    // reveal while new text streams in, so the reveal cannot answer "is the turn over".
    val finished = closed || !streaming
    val alpha = rememberAtomicRevealAlpha(reveal)
    var errors by remember(source) { mutableStateOf(emptyList<OpenUIError>()) }
    if (remember(source) { isOversizeFence(source) }) {
        // Draws nothing and parses nothing: the reply's text already stands on its own.
        SideEffect(Unit) { Log.i(GENUI_LOG_TAG, "genui_oversize") }
        return
    }
    CompositionLocalProvider(
        // Chips only end a finished reply, so anywhere else gets no callback and draws none.
        LocalReplyDraft provides onReply.takeIf { isFinalBlock && !streaming },
        LocalGenUiFileOpener provides onOpenFile,
        // Scalars inside `children` take the body style, as they did when the tree was drawn here.
        LocalOpenUITextStyle provides
            MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
    ) {
        Column(
            modifier =
                modifier
                    .fillMaxWidth()
                    .graphicsLayer { this.alpha = alpha.value },
        ) {
            OpenUIView(
                source = source,
                isStreaming = !finished,
                library = ChatGenUiLibrary.library,
                modifier = Modifier.fillMaxWidth(),
                onError = { errors = it },
            )
            // An error means a component, a Card child or an optional prop was dropped; the rest draws.
            val reasons = errors.filter { it.severity == null }.map { it.code.wire }.distinct()
            if (finished && reasons.isNotEmpty()) GenUiHint(reasons.joinToString(", "))
        }
    }
}

@Composable
private fun GenUiHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MarkdownTheme.colors.textSecondary,
    )
}
