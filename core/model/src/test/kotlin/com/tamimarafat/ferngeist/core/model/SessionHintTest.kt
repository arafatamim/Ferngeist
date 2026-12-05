package com.tamimarafat.ferngeist.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SessionHintTest {
    @Test
    fun a_wrapped_body_strips_to_nothing() {
        assertEquals("", SessionHint.strip(SessionHint.wrap("charts are available")))
    }

    @Test
    fun text_around_the_span_is_preserved() {
        val hint = SessionHint.wrap("charts are available")

        assertEquals("before\n\nafter", SessionHint.strip("before\n$hint\nafter"))
    }

    @Test
    fun a_span_without_both_tags_is_left_alone() {
        val openTag = SessionHint.wrap("unfinished").substringBefore('\n')
        val closeTag = SessionHint.wrap("unfinished").substringAfterLast('\n')

        listOf("$openTag\nunfinished", "unfinished\n$closeTag", "plain text").forEach {
            assertEquals(it, SessionHint.strip(it))
        }
    }
}
