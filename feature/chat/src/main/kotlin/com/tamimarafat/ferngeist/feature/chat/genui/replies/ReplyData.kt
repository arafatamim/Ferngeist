package com.tamimarafat.ferngeist.feature.chat.genui.replies

import com.openui.lang.OpenUIValue

internal const val MAX_REPLY_OPTIONS = 4
internal const val MAX_REPLY_CHARS = 60

/** Why a `SuggestedReplies` draws nothing: a non-string entry, a limit, or nothing left to show. */
internal enum class ReplyFailure {
    MALFORMED,
    TOO_MANY_OPTIONS,
    OPTION_TOO_LONG,
    EMPTY,
}

internal sealed interface ReplyParse {
    data class Valid(
        val options: List<String>,
    ) : ReplyParse

    data class Invalid(
        val failure: ReplyFailure,
    ) : ReplyParse
}

/** The line logged once per component when chips may draw; the composable only writes it. */
internal val ReplyParse.logOutcome: String
    get() =
        when (this) {
            is ReplyParse.Valid -> "replies_ok"
            is ReplyParse.Invalid -> "replies_invalid: ${failure.name.lowercase()}"
        }

/**
 * Turns a `SuggestedReplies` list into the texts its chips show. Raw entries count against the
 * option cap before blanks and duplicates drop, so a list cannot hide its width.
 */
internal fun parseReplies(options: List<OpenUIValue>): ReplyParse {
    if (options.size > MAX_REPLY_OPTIONS) return ReplyParse.Invalid(ReplyFailure.TOO_MANY_OPTIONS)
    val texts = options.map { it.stringOrNull() ?: return ReplyParse.Invalid(ReplyFailure.MALFORMED) }
    val trimmed = texts.map { it.trim() }
    val kept = trimmed.filter { it.isNotEmpty() }.distinct()
    return when {
        trimmed.any { it.length > MAX_REPLY_CHARS } -> ReplyParse.Invalid(ReplyFailure.OPTION_TOO_LONG)
        kept.isEmpty() -> ReplyParse.Invalid(ReplyFailure.EMPTY)
        else -> ReplyParse.Valid(kept)
    }
}
