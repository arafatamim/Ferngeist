package com.tamimarafat.ferngeist.feature.chat.selection

import org.junit.Assert.assertEquals
import org.junit.Test

class ReplyDraftTest {
    @Test
    fun `an empty draft takes the reply alone`() {
        assertEquals("Run the tests", appendReplyDraft("", "Run the tests"))
    }

    @Test
    fun `a non-empty draft keeps its text above the reply`() {
        assertEquals("Draft\n\nRun the tests", appendReplyDraft("Draft", "Run the tests"))
    }
}
