package com.tamimarafat.ferngeist.feature.chat.genui.replies

import com.tamimarafat.ferngeist.feature.chat.genui.ChatGenUiLibrary
import com.tamimarafat.ferngeist.genui.GenUiInterpreter
import com.tamimarafat.ferngeist.genui.GenUiSnapshot
import com.tamimarafat.ferngeist.genui.GenUiValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A replies fence goes through the same interpreter and catalogue the app uses, then [parseReplies].
 * A failure here is a fence an agent wrote correctly that Ferngeist would draw as nothing, or a
 * fence past a limit that it would try to draw.
 */
class ReplyDataTest {
    private val library = ChatGenUiLibrary.library

    @Test
    fun parse_rootSuggestedReplies_keepsOptionsInOrder() {
        val result = parse("""root = SuggestedReplies(["Show the diff", "Run the tests"])""")

        assertEquals(ReplyParse.Valid(listOf("Show the diff", "Run the tests")), result)
    }

    @Test
    fun parse_suggestedRepliesInsideCard_isValid() {
        val result = parse("""root = Card("Next", [SuggestedReplies(["Show the diff"])])""")

        assertEquals(ReplyParse.Valid(listOf("Show the diff")), result)
    }

    @Test
    fun parse_blankAndDuplicateOptions_areDropped() {
        val result =
            parse("""root = SuggestedReplies(["  Show the diff  ", "   ", "Show the diff", "Run the tests"])""")

        assertEquals(ReplyParse.Valid(listOf("Show the diff", "Run the tests")), result)
    }

    @Test
    fun parse_moreOptionsThanLimit_failsAsTooManyOptions() {
        val options = List(MAX_REPLY_OPTIONS + 1) { "\"option $it\"" }.joinToString(", ")

        assertInvalid(ReplyFailure.TOO_MANY_OPTIONS, """root = SuggestedReplies([$options])""")
    }

    @Test
    fun parse_optionOverCharacterLimit_failsAsOptionTooLong() {
        val long = "x".repeat(MAX_REPLY_CHARS + 1)

        assertInvalid(ReplyFailure.OPTION_TOO_LONG, """root = SuggestedReplies(["$long"])""")
    }

    @Test
    fun parse_nonStringOption_failsAsMalformed() {
        val component =
            GenUiValue.Component(
                "SuggestedReplies",
                mapOf("options" to GenUiValue.Arr(listOf(GenUiValue.Str("ok"), GenUiValue.Num(1.0)))),
            )

        assertEquals(ReplyParse.Invalid(ReplyFailure.MALFORMED), parseReplies(component))
    }

    @Test
    fun parse_noOptionsLeft_failsAsEmpty() {
        assertInvalid(ReplyFailure.EMPTY, """root = SuggestedReplies([])""")
        assertInvalid(ReplyFailure.EMPTY, """root = SuggestedReplies(["", "   "])""")
    }

    private fun assertInvalid(
        failure: ReplyFailure,
        source: String,
    ) {
        assertEquals(ReplyParse.Invalid(failure), parse(source))
    }

    /** Interprets [source] as a finished fence and parses its one `SuggestedReplies`; the catalogue must accept it. */
    private fun parse(source: String): ReplyParse {
        val snapshot = GenUiInterpreter(library).update(source, finished = true)
        assertTrue(snapshot.errors.joinToString(), snapshot.errors.isEmpty())
        return parseReplies(snapshot.suggestions())
    }

    private fun GenUiSnapshot.suggestions(): GenUiValue.Component {
        val root = checkNotNull(root) { "the fence has no entry" }
        if (root.type == "SuggestedReplies") return root
        return root.children().filterIsInstance<GenUiValue.Component>().single { it.type == "SuggestedReplies" }
    }
}
