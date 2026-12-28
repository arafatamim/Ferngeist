package com.tamimarafat.ferngeist.feature.chat.genui

import com.adamglin.compose.markdown.core.model.BlockNode
import com.tamimarafat.ferngeist.feature.chat.chart.isChartFence
import com.tamimarafat.ferngeist.feature.chat.genui.findings.isFindingsFence
import com.tamimarafat.ferngeist.feature.chat.genui.replies.isRepliesFence

/**
 * How the `replies`, `chart` and `findings` fences of one prose run draw; without one, a fence is source. [growing] is true
 * while the message still streams, so an unterminated fence is not final yet. [openFrom] is where the block still being
 * written starts, or null once the message is finished.
 */
internal data class FencePlacement(
    val growing: Boolean,
    val openFrom: Int?,
) {
    /** Whether [table] has all its rows. */
    fun isComplete(table: BlockNode.TableBlock): Boolean = openFrom == null || table.range.start < openFrom
}

internal fun fencePlacement(
    blocks: List<BlockNode>,
    growing: Boolean,
) = FencePlacement(
    growing = growing,
    openFrom =
        blocks
            .lastOrNull()
            ?.range
            ?.start
            .takeIf { growing },
)

/** The body of the `replies` fence these blocks end on: suggested replies only close a response. */
internal fun List<BlockNode>.closingReplies(): String? =
    (lastOrNull() as? BlockNode.FencedCodeBlock)?.takeIf { it.isRepliesFence }?.literal

/**
 * A replies, chart or findings fence costs a step rather than its source length: it is never drawn
 * character by character, so counting the source would walk the cursor over text nothing draws and
 * delay whatever follows it. Every other fence reveals its literal source.
 */
internal fun BlockNode.FencedCodeBlock.revealCost(): Int =
    if (isRepliesFence || isChartFence || isFindingsFence) 1 else literal.length
