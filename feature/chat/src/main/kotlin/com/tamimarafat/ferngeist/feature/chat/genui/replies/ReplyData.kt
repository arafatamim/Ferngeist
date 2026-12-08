package com.tamimarafat.ferngeist.feature.chat.genui.replies

internal const val MAX_REPLY_OPTIONS = 4
internal const val MAX_REPLY_CHARS = 60

/** Why a `SuggestedReplies` draws nothing. The runtime checks the list type; these are what it cannot see. */
internal enum class ReplyFailure {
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

/**
 * Turns a validated `SuggestedReplies` list into the texts its chips show. Raw entries count
 * against the option cap before blanks and duplicates drop, so a list cannot hide its width.
 */
internal fun parseReplies(options: List<String>): ReplyParse {
    val trimmed = options.map { it.trim() }
    val kept = trimmed.filter { it.isNotEmpty() }.distinct()
    val failure =
        when {
            options.size > MAX_REPLY_OPTIONS -> ReplyFailure.TOO_MANY_OPTIONS
            trimmed.any { it.length > MAX_REPLY_CHARS } -> ReplyFailure.OPTION_TOO_LONG
            kept.isEmpty() -> ReplyFailure.EMPTY
            else -> null
        }
    return failure?.let(ReplyParse::Invalid) ?: ReplyParse.Valid(kept)
}
