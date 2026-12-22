package com.tamimarafat.ferngeist.feature.chat.genui

import com.tamimarafat.ferngeist.core.model.SessionHint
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
                "MAX_CHART_SERIES",
                "MAX_CHART_POINTS",
                "MAX_REPLY_OPTIONS",
                "MAX_REPLY_CHARS",
                "MAX_MAP_NODES",
                "MAX_MAP_EDGES",
                "MAX_MAP_TITLE_CHARS",
                "MAX_MAP_ID_CHARS",
                "MAX_MAP_LABEL_CHARS",
                "MAX_MAP_NOTE_CHARS",
                "MAX_MAP_EDGE_LABEL_CHARS",
                "MAX_MAP_PATH_CHARS",
                "MAX_GENUI_SOURCE_KB",
            )
    }
}
