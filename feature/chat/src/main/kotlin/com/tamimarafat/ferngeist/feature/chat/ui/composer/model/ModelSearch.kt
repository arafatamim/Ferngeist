package com.tamimarafat.ferngeist.feature.chat.ui.composer.model

import com.tamimarafat.ferngeist.core.model.ChatConfigChoice
import com.tamimarafat.ferngeist.feature.chat.ui.composer.search.FUZZY_RANK
import com.tamimarafat.ferngeist.feature.chat.ui.composer.search.SearchField
import com.tamimarafat.ferngeist.feature.chat.ui.composer.search.nonAlphanumeric
import com.tamimarafat.ferngeist.feature.chat.ui.composer.search.searchKey

/**
 * How well [choice] answers [query], lower is better, or null when it doesn't. Every query word must
 * turn up in the label, value, description or [groupLabel] ignoring case and punctuation, or else
 * fuzzily (its letters in order, from a word start) in the label or value: "dsv4f" finds
 * DeepSeek V4.1 Flash. Exact hits rank 0 when the label starts with the query, 1 when one of its
 * words does, 2 otherwise; any fuzzy word drops the choice below them, tighter runs first.
 */
internal fun modelMatchRank(
    choice: ChatConfigChoice,
    groupLabel: String?,
    query: String,
): Int? {
    val words = query.split(nonAlphanumeric).map { it.lowercase() }.filter { it.isNotEmpty() }
    // Each field is keyed on its own so a word can't match across the seam of two fields.
    val exactFields = listOfNotNull(choice.label, choice.value, choice.description, groupLabel).map { it.searchKey() }
    val label = SearchField(choice.label)
    val fuzzyFields = listOf(label, SearchField(choice.value))
    val wordCosts =
        words.map { word ->
            if (exactFields.any { it.contains(word) }) 0 else fuzzyFields.mapNotNull { it.fuzzyGaps(word) }.minOrNull()
        }
    if (wordCosts.any { it == null }) return null
    return when {
        wordCosts.any { it != 0 } -> FUZZY_RANK + wordCosts.sumOf { it ?: 0 }
        label.key.startsWith(words.joinToString("")) -> 0
        words.isNotEmpty() && label.hasWordStartingWith(words.first()) -> 1
        else -> 2
    }
}
