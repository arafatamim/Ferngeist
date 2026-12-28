package com.tamimarafat.ferngeist.feature.chat.genui.replies

import com.adamglin.compose.markdown.core.model.BlockNode

internal const val MAX_REPLY_OPTIONS = 4
internal const val MAX_REPLY_CHARS = 60

internal val BlockNode.FencedCodeBlock.isRepliesFence: Boolean
    get() = (languageHint ?: infoString).orEmpty().trim().equals("replies", ignoreCase = true)

/** Why a `replies` fence draws nothing: a limit, or nothing left to show. */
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

/** The line logged once per fence when chips may draw; the composable only writes it. */
internal val ReplyParse.logOutcome: String
    get() =
        when (this) {
            is ReplyParse.Valid -> "replies_ok"
            is ReplyParse.Invalid -> "replies_invalid: ${failure.name.lowercase()}"
        }

private val listMarker = Regex("""^([-*+]|\d+[.)])(\s+|$)""")

/** Turns the body of a `replies` fence, one option per line, into the texts its chips show. */
internal fun parseReplies(source: String): ReplyParse {
    val options =
        source
            .lines()
            .map { it.trim().replace(listMarker, "") }
            .filter { it.isNotEmpty() }
            .distinct()
    return when {
        options.isEmpty() -> ReplyParse.Invalid(ReplyFailure.EMPTY)
        options.size > MAX_REPLY_OPTIONS -> ReplyParse.Invalid(ReplyFailure.TOO_MANY_OPTIONS)
        options.any { it.length > MAX_REPLY_CHARS } -> ReplyParse.Invalid(ReplyFailure.OPTION_TOO_LONG)
        else -> ReplyParse.Valid(options)
    }
}
