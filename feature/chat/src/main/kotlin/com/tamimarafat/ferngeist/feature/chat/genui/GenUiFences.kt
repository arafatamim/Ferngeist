package com.tamimarafat.ferngeist.feature.chat.genui

import com.adamglin.compose.markdown.core.model.BlockId
import com.adamglin.compose.markdown.core.model.BlockNode
import com.tamimarafat.ferngeist.feature.chat.chart.isChartFence

/** The fence tags the spec uses: `openui` in its fixtures, `openui-lang` in `language.md`. */
private val genUiFences = setOf("openui", "openui-lang")

internal val BlockNode.FencedCodeBlock.isGenUiFence: Boolean
    get() = (languageHint ?: infoString).orEmpty().trim().lowercase() in genUiFences

// Provisional limit from the design's Stage 0; changed only with evidence from agent runs.
internal const val MAX_GENUI_SOURCE_BYTES = 4 * 1024

/** The byte cap bounds what one reply can make the app parse and lay out. */
internal fun isOversizeFence(source: String): Boolean =
    // A UTF-8 string is never shorter in bytes than in chars, so a long fence is rejected unencoded.
    source.length > MAX_GENUI_SOURCE_BYTES || source.encodeToByteArray().size > MAX_GENUI_SOURCE_BYTES

/**
 * How the `openui` and `chart` fences of one prose run draw; without one, a fence is source. [growing] is true
 * while the message still streams, so an unterminated fence is not final yet. [replyFence] is the
 * one block that may offer suggested replies. [openFrom] is where the block still being written
 * starts, or null once the message is finished.
 */
internal data class FencePlacement(
    val growing: Boolean,
    val replyFence: BlockId?,
    val openFrom: Int?,
) {
    /** Whether [table] has all its rows. */
    fun isComplete(table: BlockNode.TableBlock): Boolean = openFrom == null || table.range.start < openFrom
}

/** Suggested replies only end a finished reply, so its last top-level block alone may offer them. */
internal fun fencePlacement(
    blocks: List<BlockNode>,
    growing: Boolean,
    endsReply: Boolean,
) = FencePlacement(
    growing = growing,
    replyFence = blocks.lastOrNull()?.id.takeIf { endsReply && !growing },
    openFrom =
        blocks
            .lastOrNull()
            ?.range
            ?.start
            .takeIf { growing },
)

/**
 * A genui or chart fence costs a step rather than its source length: it is drawn whole, not
 * character by character, so counting the source would walk the cursor over text nothing draws and
 * delay whatever follows it. Every other fence reveals its literal source.
 */
internal fun BlockNode.FencedCodeBlock.revealCost(): Int = if (isGenUiFence || isChartFence) 1 else literal.length
