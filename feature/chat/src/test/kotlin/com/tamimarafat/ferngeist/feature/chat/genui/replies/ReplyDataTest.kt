package com.tamimarafat.ferngeist.feature.chat.genui.replies

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What the body of a `replies` fence offers. A failure here is either a list past a limit the app
 * would draw, or a valid one it would drop.
 */
class ReplyDataTest {
    @Test
    fun parse_listItems_keepOrderAndLoseTheirMarkers() {
        val expected = ReplyParse.Valid(listOf("Show the diff", "Run the tests"))

        assertEquals(expected, parseReplies("- Show the diff\n- Run the tests\n"))
        assertEquals(expected, parseReplies("* Show the diff\n+ Run the tests"))
        assertEquals(expected, parseReplies("1. Show the diff\r\n2) Run the tests"))
        assertEquals(expected, parseReplies("Show the diff\nRun the tests"))
    }

    @Test
    fun parse_dashOrNumberInsideAnOption_isKept() {
        assertEquals(
            ReplyParse.Valid(listOf("--dry-run first", "Fix 2. and 3.", "3.5 looks wrong")),
            parseReplies("- --dry-run first\n- Fix 2. and 3.\n3.5 looks wrong"),
        )
    }

    @Test
    fun parse_blankAndDuplicateOptions_areDropped() {
        assertEquals(
            ReplyParse.Valid(listOf("Show the diff", "Run the tests")),
            parseReplies(
                """
                |-   Show the diff  
                |
                |-
                |- Show the diff
                |- Run the tests
                """.trimMargin(),
            ),
        )
    }

    @Test
    fun parse_moreOptionsThanLimit_failsAsTooManyOptions() {
        val source = List(MAX_REPLY_OPTIONS + 1) { "- option $it" }.joinToString("\n")

        assertEquals(ReplyParse.Invalid(ReplyFailure.TOO_MANY_OPTIONS), parseReplies(source))
    }

    @Test
    fun parse_optionOverCharacterLimit_failsAsOptionTooLong() {
        val long = "x".repeat(MAX_REPLY_CHARS + 1)

        assertEquals(ReplyParse.Invalid(ReplyFailure.OPTION_TOO_LONG), parseReplies("- $long"))
    }

    @Test
    fun parse_noOptionsLeft_failsAsEmpty() {
        assertEquals(ReplyParse.Invalid(ReplyFailure.EMPTY), parseReplies(""))
        assertEquals(ReplyParse.Invalid(ReplyFailure.EMPTY), parseReplies("-\n  \n"))
    }
}
