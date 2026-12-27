package com.tamimarafat.ferngeist.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionHintTest {
    @Test
    fun a_wrapped_body_strips_to_nothing() {
        assertEquals("", SessionHint.strip(SessionHint.wrap("charts are available")))
    }

    @Test
    fun only_a_span_that_opens_the_text_is_removed() {
        val hint = SessionHint.wrap("charts are available")
        val quoted = "Explain $hint please"

        assertEquals("after", SessionHint.strip("$hint\nafter"))
        assertEquals("the user wrote these tags", quoted, SessionHint.strip(quoted))
    }

    @Test
    fun a_span_without_both_tags_is_left_alone() {
        val openTag = SessionHint.wrap("unfinished").substringBefore('\n')
        val closeTag = SessionHint.wrap("unfinished").substringAfterLast('\n')

        listOf("$openTag\nunfinished", "unfinished\n$closeTag", "plain text").forEach {
            assertEquals(it, SessionHint.strip(it))
        }
    }

    @Test
    fun a_title_cut_from_the_hinted_first_prompt_is_no_title() {
        val firstPrompt = "${SessionHint.wrap("charts are available ".repeat(20))}fix the build"
        val oneLine = firstPrompt.replace('\n', ' ')

        assertNull(SessionHint.titleOrNull("${oneLine.take(117)}..."))
        assertNull(SessionHint.titleOrNull(firstPrompt))
    }

    @Test
    fun a_name_the_agent_chose_is_kept() {
        assertEquals("Fix the build", SessionHint.titleOrNull("Fix the build"))
    }
}
