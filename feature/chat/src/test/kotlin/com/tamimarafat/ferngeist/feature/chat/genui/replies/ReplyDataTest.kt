package com.tamimarafat.ferngeist.feature.chat.genui.replies

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The limits the catalogue cannot express, applied to the typed options the runtime already
 * validated. A failure here is either a list past a limit the app would draw, or a valid one it
 * would drop.
 */
class ReplyDataTest {
    @Test
    fun parse_options_keepsOrder() {
        assertEquals(
            ReplyParse.Valid(listOf("Show the diff", "Run the tests")),
            parseReplies(listOf("Show the diff", "Run the tests")),
        )
    }

    @Test
    fun parse_blankAndDuplicateOptions_areDropped() {
        assertEquals(
            ReplyParse.Valid(listOf("Show the diff", "Run the tests")),
            parseReplies(listOf("  Show the diff  ", "   ", "Show the diff", "Run the tests")),
        )
    }

    @Test
    fun parse_moreOptionsThanLimit_failsAsTooManyOptions() {
        val options = List(MAX_REPLY_OPTIONS + 1) { "option $it" }

        assertEquals(ReplyParse.Invalid(ReplyFailure.TOO_MANY_OPTIONS), parseReplies(options))
    }

    @Test
    fun parse_optionOverCharacterLimit_failsAsOptionTooLong() {
        val long = "x".repeat(MAX_REPLY_CHARS + 1)

        assertEquals(ReplyParse.Invalid(ReplyFailure.OPTION_TOO_LONG), parseReplies(listOf(long)))
    }

    @Test
    fun parse_noOptionsLeft_failsAsEmpty() {
        assertEquals(ReplyParse.Invalid(ReplyFailure.EMPTY), parseReplies(emptyList()))
        assertEquals(ReplyParse.Invalid(ReplyFailure.EMPTY), parseReplies(listOf("", "   ")))
    }
}
