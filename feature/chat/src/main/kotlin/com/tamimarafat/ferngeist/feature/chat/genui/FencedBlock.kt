package com.tamimarafat.ferngeist.feature.chat.genui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.adamglin.compose.markdown.core.model.BlockNode
import com.tamimarafat.ferngeist.feature.chat.chart.isChartFence
import com.tamimarafat.ferngeist.feature.chat.genui.findings.FindingsFenceBlock
import com.tamimarafat.ferngeist.feature.chat.genui.findings.isFindingsFence
import com.tamimarafat.ferngeist.feature.chat.genui.replies.isRepliesFence
import com.tamimarafat.ferngeist.feature.chat.markdown.BlockReveal
import com.tamimarafat.ferngeist.feature.chat.markdown.ChartFenceBlock
import com.tamimarafat.ferngeist.feature.chat.markdown.CodeBlock
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownBlockStyles
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownHost
import com.tamimarafat.ferngeist.feature.chat.markdown.rememberAtomicRevealAlpha

/** A fence: a chart or findings in the transcript's prose, and its source anywhere else. */
@Composable
internal fun FencedBlock(
    block: BlockNode.FencedCodeBlock,
    styles: MarkdownBlockStyles,
    host: MarkdownHost?,
    reveal: BlockReveal?,
    modifier: Modifier = Modifier,
) {
    val fences = host?.fences
    if (fences != null && block.isRepliesFence) {
        // Draws nothing here: the turn's footer offers the chips, under its status line.
    } else if (fences != null && block.isChartFence) {
        ChartFenceBlock(block, styles, growing = fences.growing, modifier = modifier, reveal = reveal)
    } else if (fences != null && block.isFindingsFence) {
        val alpha = rememberAtomicRevealAlpha(reveal)
        val whole = modifier.graphicsLayer { this.alpha = alpha.value }
        FindingsFenceBlock(block, styles, host, growing = fences.growing, modifier = whole)
    } else {
        CodeBlock(
            literal = block.literal,
            languageHint = block.languageHint,
            infoString = block.infoString,
            isClosed = block.isClosed,
            styles = styles,
            modifier = modifier,
            reveal = reveal,
        )
    }
}
