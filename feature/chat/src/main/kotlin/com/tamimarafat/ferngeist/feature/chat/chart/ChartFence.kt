package com.tamimarafat.ferngeist.feature.chat.chart

import com.adamglin.compose.markdown.core.model.BlockNode
import com.tamimarafat.ferngeist.feature.chat.IncrementalMarkdown

/** A `chart` fence that holds one table: ` ```chart line "p95 by build" `, both words optional. */
internal data class ChartFence(
    val request: ChartRequest,
    val title: String?,
    val table: BlockNode.TableBlock,
)

private val BlockNode.FencedCodeBlock.infoWords: List<String>
    get() = infoString.orEmpty().trim().split(whitespace)

internal val BlockNode.FencedCodeBlock.isChartFence: Boolean
    get() = infoWords.first().equals("chart", ignoreCase = true)

/** Whether the rows of an unfinished fence may still turn out to be a table. */
internal val BlockNode.FencedCodeBlock.mayBecomeTable: Boolean
    get() = literal.isBlank() || literal.trimStart().startsWith('|')

/** Null unless the body is exactly one table: other tools have `chart` fences of their own. */
internal fun BlockNode.FencedCodeBlock.readChartFence(): ChartFence? {
    val blocks = IncrementalMarkdown().apply { update(literal) }.document.blocks
    val table = blocks.singleOrNull() as? BlockNode.TableBlock ?: return null
    val word = infoWords.getOrNull(1)
    return ChartFence(
        request = ChartRequest(ChartKind.entries.find { it.name.equals(word, ignoreCase = true) }),
        title = quotedTitle.find(infoString.orEmpty())?.groupValues?.get(1),
        table = table,
    )
}

private val whitespace = Regex("""\s+""")
private val quotedTitle = Regex(""""(.*\S.*)"""")
