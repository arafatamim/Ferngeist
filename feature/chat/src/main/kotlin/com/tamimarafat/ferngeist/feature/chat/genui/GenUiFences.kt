package com.tamimarafat.ferngeist.feature.chat.genui

import com.adamglin.compose.markdown.core.model.BlockNode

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
 * A genui fence is the one block that costs a step rather than its source length: the renderer
 * draws a component tree, not the characters, so counting the source would walk the cursor over
 * text nothing draws and delay whatever follows it. Every other fence reveals its literal source.
 */
internal fun BlockNode.FencedCodeBlock.revealCost(): Int = if (isGenUiFence) 1 else literal.length
