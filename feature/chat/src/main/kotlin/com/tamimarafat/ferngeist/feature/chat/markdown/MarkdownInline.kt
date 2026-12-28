package com.tamimarafat.ferngeist.feature.chat.markdown

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import com.adamglin.compose.markdown.core.model.BlockNode
import com.adamglin.compose.markdown.core.model.InlineNode

internal fun List<InlineNode>.toAnnotatedString(
    styles: MarkdownInlineStyles =
        MarkdownInlineStyles(
            emphasis = SpanStyle(fontStyle = FontStyle.Italic),
            strong = SpanStyle(fontWeight = FontWeight.Bold),
            strike = SpanStyle(textDecoration = TextDecoration.LineThrough),
            code = SpanStyle(fontFamily = FontFamily.Monospace),
            link =
                TextLinkStyles(
                    style = SpanStyle(textDecoration = TextDecoration.Underline),
                ),
        ),
    chips: InlineChips? = null,
): AnnotatedString =
    buildAnnotatedString {
        appendInlineNodes(nodes = this@toAnnotatedString, styles = styles, chips = chips)
    }

/** [inlineChips] once [reveal] has settled: a chip landing mid-reveal would jump under the cursor. */
@Composable
private fun settledChips(
    reveal: BlockReveal?,
    inlineChips: InlineChips?,
): InlineChips? {
    val chips = inlineChips ?: return null
    val settled by remember(reveal) { derivedStateOf { reveal == null || reveal.run.isSettled } }
    return chips.takeIf { settled }
}

@Composable
internal fun MarkdownInlineText(
    text: AnnotatedString,
    style: TextStyle,
    modifier: Modifier = Modifier,
    fillMaxWidth: Boolean = true,
) {
    BasicText(
        text = text,
        style = style,
        modifier = if (fillMaxWidth) modifier.fillMaxWidth() else modifier,
    )
}

/** Body text that reveals with [reveal], [inlineChips]' matches drawn once it settles. */
@Composable
internal fun RevealInlines(
    inlines: List<InlineNode>,
    styles: MarkdownBlockStyles,
    reveal: BlockReveal?,
    inlineChips: InlineChips?,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.widthIn(max = markdownReadingWidth).fillMaxWidth()) {
        val chips = settledChips(reveal, inlineChips)
        val (text, inlineContent) = inlines.toChipText(styles.inline, chips, constraints.maxWidth)
        RevealText(
            text = text,
            style = MarkdownTheme.typography.bodyLarge,
            reveal = if (chips != null) null else reveal,
            inlineContent = inlineContent,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun AnnotatedString.Builder.appendInlineNodes(
    nodes: List<InlineNode>,
    styles: MarkdownInlineStyles,
    chips: InlineChips? = null,
) {
    nodes.forEach { node ->
        when (node) {
            is InlineNode.CodeSpan -> {
                appendWithChips(node.literal, chips, styles.code)
            }

            is InlineNode.Emphasis -> {
                withStyle(styles.emphasis) {
                    appendInlineNodes(node.children, styles, chips)
                }
            }

            is InlineNode.HardBreak -> {
                append("\n")
            }

            is InlineNode.Link -> {
                appendLink(node, styles, chips)
            }

            is InlineNode.SoftBreak -> {
                append("\n")
            }

            is InlineNode.Image -> {
                appendInlineNodes(node.alt, styles)
            }

            is InlineNode.Strikethrough -> {
                withStyle(styles.strike) {
                    appendInlineNodes(node.children, styles, chips)
                }
            }

            is InlineNode.Strong -> {
                withStyle(styles.strong) {
                    appendInlineNodes(node.children, styles, chips)
                }
            }

            is InlineNode.Text -> {
                appendWithChips(node.literal, chips)
            }

            // ponytail: math renders as its raw source. No LaTeX renderer is wired up; swap in a
            // MathRenderer only if an agent actually emits $$ math in chat.
            is InlineNode.MathSpan -> {
                append(node.latex)
            }
        }
    }
}

/** A workspace source link as a chip, a web link for the URI handler, anything else as its label alone. */
private fun AnnotatedString.Builder.appendLink(
    node: InlineNode.Link,
    styles: MarkdownInlineStyles,
    chips: InlineChips?,
) {
    val file = chips?.link?.invoke(node.destination)
    when {
        file != null -> {
            val (id, suffix) = file
            appendInlineNodes(node.children, styles)
            append(" (")
            appendInlineContent(id, id.substringBefore('\n'))
            append(suffix)
            append(")")
        }

        isWebDestination(node.destination) -> {
            withLink(LinkAnnotation.Url(url = node.destination, styles = styles.link)) {
                appendInlineNodes(node.children, styles)
            }
        }

        // A host path means nothing to the browser; its attachment card opens it.
        else -> {
            appendInlineNodes(node.children, styles)
        }
    }
}

private val urlScheme = Regex("^[A-Za-z][A-Za-z0-9+.-]+:")

/** A destination the URI handler can open: any scheme but `file`. A path, absolute or not, names a host file. */
internal fun isWebDestination(destination: String): Boolean =
    urlScheme.find(destination.trim())?.value?.equals("file:", ignoreCase = true) == false

/** A paragraph's inlines split around its top-level images, so each image lays out on its own. */
internal sealed interface InlineSegment {
    data class Text(
        val nodes: List<InlineNode>,
    ) : InlineSegment

    data class Image(
        val node: InlineNode.Image,
    ) : InlineSegment
}

/**
 * [this] split at its top-level images, in source order. Line breaks next to an image and runs of
 * nothing but whitespace are dropped: the image's own line already separates them.
 *
 * shortcut: an image nested in a link or emphasis stays alt text; split those too if agents send badges.
 */
internal fun List<InlineNode>.imageSegments(): List<InlineSegment> {
    val segments = mutableListOf<InlineSegment>()
    val text = mutableListOf<InlineNode>()

    fun flush() {
        val trimmed = text.dropWhile { it.isBreak() }.dropLastWhile { it.isBreak() }
        if (trimmed.any { !it.isBreak() && !(it is InlineNode.Text && it.literal.isBlank()) }) {
            segments += InlineSegment.Text(trimmed)
        }
        text.clear()
    }
    forEach { node ->
        if (node is InlineNode.Image) {
            flush()
            segments += InlineSegment.Image(node)
        } else {
            text += node
        }
    }
    flush()
    return segments
}

private fun InlineNode.isBreak(): Boolean = this is InlineNode.SoftBreak || this is InlineNode.HardBreak

@Composable
internal fun MarkdownHeading(
    block: BlockNode.Heading,
    styles: MarkdownBlockStyles,
    reveal: BlockReveal?,
    inlineChips: InlineChips?,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.widthIn(max = markdownReadingWidth).fillMaxWidth()) {
        val chips = settledChips(reveal, inlineChips)
        val (text, inlineContent) = block.children.toChipText(styles.inline, chips, constraints.maxWidth)
        RevealText(
            text = text,
            reveal = if (chips != null) null else reveal,
            inlineContent = inlineContent,
            style =
                when (block.level) {
                    1 -> MarkdownTheme.typography.headlineLarge
                    2 -> MarkdownTheme.typography.headlineMedium
                    3 -> MarkdownTheme.typography.headlineSmall
                    4 -> MarkdownTheme.typography.titleLarge
                    5 -> MarkdownTheme.typography.titleMedium
                    else -> MarkdownTheme.typography.titleSmall
                },
            modifier = Modifier.fillMaxWidth().semantics { heading() },
        )
    }
}
