package com.tamimarafat.ferngeist.feature.chat.ui.composer.search

internal val nonAlphanumeric = Regex("[^\\p{L}\\p{N}]+")

/** Where fuzzy-only matches start ranking, below every exact tier. */
internal const val FUZZY_RANK = 3

/** Lowercase letters and digits only, so "GPT-4.1", "gpt 4.1" and "gpt41" all compare equal. */
internal fun String.searchKey(): String = lowercase().replace(nonAlphanumeric, "")

/** A field's [key] plus where each of its words starts in it, so fuzzy hits can anchor to a word. */
internal class SearchField(
    text: String,
) {
    private val words = text.lowercase().split(nonAlphanumeric).filter { it.isNotEmpty() }
    val key = words.joinToString("")
    private val wordStarts = words.runningFold(0) { at, word -> at + word.length }.dropLast(1)

    fun hasWordStartingWith(prefix: String): Boolean = wordStarts.any { key.startsWith(prefix, it) }

    /**
     * Letters skipped taking [word]'s characters in order from one of this field's word starts, or
     * null when no word start leads into it. Anchoring at a word keeps "eekf" off "DeepSeek Flash".
     */
    fun fuzzyGaps(word: String): Int? = wordStarts.mapNotNull { start -> gapsFrom(start, word) }.minOrNull()

    // shortcut: greedy leftmost, so a later and tighter run can be missed; fine for model names.
    private fun gapsFrom(
        start: Int,
        word: String,
    ): Int? {
        if (key.getOrNull(start) != word.first()) return null
        val end = word.drop(1).fold(start) { at, c -> key.indexOf(c, at + 1).takeIf { it >= 0 } ?: return null }
        return end - start + 1 - word.length
    }
}
