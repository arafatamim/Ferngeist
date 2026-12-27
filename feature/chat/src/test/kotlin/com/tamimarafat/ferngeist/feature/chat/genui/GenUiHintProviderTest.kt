package com.tamimarafat.ferngeist.feature.chat.genui

import com.adamglin.compose.markdown.core.model.BlockNode
import com.tamimarafat.ferngeist.core.model.SessionHint
import com.tamimarafat.ferngeist.feature.chat.IncrementalMarkdown
import com.tamimarafat.ferngeist.feature.chat.chart.isChartFence
import com.tamimarafat.ferngeist.feature.chat.chart.readChartFence
import com.tamimarafat.ferngeist.feature.chat.genui.findings.isFindingsFence
import com.tamimarafat.ferngeist.feature.chat.genui.findings.readFindings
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
    fun the_resource_states_every_limit_constant() {
        val resource =
            checkNotNull(javaClass.getResourceAsStream("/genui/genui_hint.md")) {
                "/genui/genui_hint.md is missing from the module's resources"
            }.bufferedReader().use { it.readText() }

        LIMIT_CONSTANTS.forEach { name ->
            assertTrue("the resource does not mention %$name%", "%$name%" in resource)
        }
    }

    private companion object {
        val PLACEHOLDER = Regex("%[A-Z_]+%")

        val LIMIT_CONSTANTS =
            listOf(
                "MAX_REPLY_OPTIONS",
                "MAX_REPLY_CHARS",
            )
    }
}
