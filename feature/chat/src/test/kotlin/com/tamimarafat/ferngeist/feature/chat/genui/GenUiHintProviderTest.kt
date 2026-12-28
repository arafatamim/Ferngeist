package com.tamimarafat.ferngeist.feature.chat.genui

import com.adamglin.compose.markdown.core.model.BlockNode
import com.tamimarafat.ferngeist.core.model.SessionHint
import com.tamimarafat.ferngeist.feature.chat.IncrementalMarkdown
import com.tamimarafat.ferngeist.feature.chat.chart.isChartFence
import com.tamimarafat.ferngeist.feature.chat.chart.readChartFence
import com.tamimarafat.ferngeist.feature.chat.genui.findings.isFindingsFence
import com.tamimarafat.ferngeist.feature.chat.genui.findings.readFindings
import com.tamimarafat.ferngeist.feature.chat.genui.replies.MAX_REPLY_CHARS
import com.tamimarafat.ferngeist.feature.chat.genui.replies.MAX_REPLY_OPTIONS
import com.tamimarafat.ferngeist.feature.chat.genui.replies.ReplyParse
import com.tamimarafat.ferngeist.feature.chat.genui.replies.isRepliesFence
import com.tamimarafat.ferngeist.feature.chat.genui.replies.parseReplies
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenUiHintProviderTest {
    @Test
    fun the_shipped_hint_is_a_body_that_round_trips_through_the_frame() {
        val hint = GenUiHintProvider().hint

        assertTrue(hint.isNotBlank())
        assertEquals("", SessionHint.strip(SessionHint.wrap(hint)))
        assertEquals("hello", SessionHint.strip("${SessionHint.wrap(hint)}\nhello"))
    }

    /** An example the app cannot draw would teach every agent a fence that shows nothing. */
    @Test
    fun the_example_fences_are_ones_the_app_draws() {
        val fences =
            IncrementalMarkdown()
                .apply { update(GenUiHintProvider().hint) }
                .document.blocks
                .filterIsInstance<BlockNode.FencedCodeBlock>()

        assertTrue(fences.single { it.isChartFence }.readChartFence() != null)
        assertTrue(readFindings(fences.single { it.isFindingsFence }.literal) != null)
        assertTrue(parseReplies(fences.single { it.isRepliesFence }.literal) is ReplyParse.Valid)
    }

    @Test
    fun the_hint_leaves_no_placeholder_unfilled() {
        assertFalse(PLACEHOLDER.containsMatchIn(GenUiHintProvider().hint))
    }

    @Test
    fun the_hint_states_the_limits_the_app_enforces() {
        val limits = "At most $MAX_REPLY_OPTIONS options, each at most $MAX_REPLY_CHARS characters"

        assertTrue(limits in GenUiHintProvider().hint)
    }

    private companion object {
        val PLACEHOLDER = Regex("%[A-Z_]+%")
    }
}
