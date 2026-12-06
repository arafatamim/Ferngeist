package com.tamimarafat.ferngeist.feature.chat.genui.replies

import com.tamimarafat.ferngeist.genui.GenUiValue

internal const val MAX_REPLY_OPTIONS = 4
internal const val MAX_REPLY_CHARS = 60

/** Why a `SuggestedReplies` draws nothing. The catalogue checks the list; these are what it cannot see. */
internal enum class ReplyFailure(
    val reason: String,
) {
    TOO_MANY_OPTIONS("too-many-options"),
    OPTION_TOO_LONG("option-too-long"),
    EMPTY("empty"),

    /** `options` is absent, not a list, or holds something that is not a string. */
    MALFORMED("malformed"),
}

internal sealed interface ReplyParse {
    data class Valid(
        val options: List<String>,
    ) : ReplyParse

    data class Invalid(
        val failure: ReplyFailure,
    ) : ReplyParse
}

/**
 * Turns a catalogue-validated `SuggestedReplies` into the texts its chips show. Raw entries count
 * against the option cap before blanks and duplicates drop, so a list cannot hide its width.
 */
internal fun parseReplies(component: GenUiValue.Component): ReplyParse {
    val items = component.array("options") ?: return ReplyParse.Invalid(ReplyFailure.MALFORMED)
    val options = trimmedOptions(items) ?: return ReplyParse.Invalid(ReplyFailure.MALFORMED)
    val kept = options.filter { it.isNotEmpty() }.distinct()
    val failure =
        when {
            items.size > MAX_REPLY_OPTIONS -> ReplyFailure.TOO_MANY_OPTIONS
            options.any { it.length > MAX_REPLY_CHARS } -> ReplyFailure.OPTION_TOO_LONG
            kept.isEmpty() -> ReplyFailure.EMPTY
            else -> null
        }
    return failure?.let(ReplyParse::Invalid) ?: ReplyParse.Valid(kept)
}

private fun trimmedOptions(items: List<GenUiValue>): List<String>? =
    items.map { (it as? GenUiValue.Str)?.value?.trim() ?: return null }
