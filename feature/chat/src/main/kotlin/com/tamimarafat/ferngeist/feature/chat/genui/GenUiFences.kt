package com.tamimarafat.ferngeist.feature.chat.genui

import com.adamglin.compose.markdown.core.model.BlockNode

/** The fence tags the spec uses: `openui` in its fixtures, `openui-lang` in `language.md`. */
private val genUiFences = setOf("openui", "openui-lang")

internal val BlockNode.FencedCodeBlock.isGenUiFence: Boolean
    get() = (languageHint ?: infoString).orEmpty().trim().lowercase() in genUiFences

/**
 * The fence a node was reached through: `Chart` needs the whole source for its byte cap, and the
 * renderer reads it from here rather than from an ambient scope. A fence is final only when the
 * message ends with it and has stopped growing; `SuggestedReplies` draws from its placement.
 */
internal data class GenUiFence(
    val source: String,
    val isFinalBlock: Boolean = false,
)

/**
 * A genui fence is the one block that costs a step rather than its source length: the renderer
 * draws a component tree, not the characters, so counting the source would walk the cursor over
 * text nothing draws and delay whatever follows it. Every other fence reveals its literal source.
 */
internal fun BlockNode.FencedCodeBlock.revealCost(): Int = if (isGenUiFence) 1 else literal.length
