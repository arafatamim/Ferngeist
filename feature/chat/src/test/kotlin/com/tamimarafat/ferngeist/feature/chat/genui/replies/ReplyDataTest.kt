package com.tamimarafat.ferngeist.feature.chat.genui.replies

import com.openui.lang.OpenUIValue
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The shape and limits the catalogue cannot express, applied to the raw options the interpreter
 * passed. A failure here is either a list past a limit the app would draw, or a valid one it
 * would drop.
 */
class ReplyDataTest {
    @Test
    fun parse_options_keepsOrder() {
        assertEquals(
            ReplyParse.Valid(listOf("Show the diff", "Run the tests")),
            parseReplies(raw("Show the diff", "Run the tests")),
        )
    }

    @Test
    fun parse_blankAndDuplicateOptions_areDropped() {
        assertEquals(
            ReplyParse.Valid(listOf("Show the diff", "Run the tests")),
            parseReplies(raw("  Show the diff  ", "   ", "Show the diff", "Run the tests")),
        )
    }

    @Test
    fun parse_moreOptionsThanLimit_failsAsTooManyOptions() {
        val options = raw(*Array(MAX_REPLY_OPTIONS + 1) { "option $it" })

        assertEquals(ReplyParse.Invalid(ReplyFailure.TOO_MANY_OPTIONS), parseReplies(options))
    }

    @Test
    fun parse_optionOverCharacterLimit_failsAsOptionTooLong() {
        val long = "x".repeat(MAX_REPLY_CHARS + 1)

        assertEquals(ReplyParse.Invalid(ReplyFailure.OPTION_TOO_LONG), parseReplies(raw(long)))
    }

    @Test
    fun parse_nonStringEntry_failsAsMalformed() {
        assertEquals(ReplyParse.Invalid(ReplyFailure.MALFORMED), parseReplies(raw("Show the diff", 3)))
    }

    @Test
    fun parse_noOptionsLeft_failsAsEmpty() {
        assertEquals(ReplyParse.Invalid(ReplyFailure.EMPTY), parseReplies(raw()))
        assertEquals(ReplyParse.Invalid(ReplyFailure.EMPTY), parseReplies(raw("", "   ")))
    }

    private fun raw(vararg values: Any): List<OpenUIValue> =
        values.map {
            when (it) {
                is String -> OpenUIValue.of(it)
                is Int -> OpenUIValue.of(it)
                else -> error("unsupported test value: $it")
            }
        }
}
