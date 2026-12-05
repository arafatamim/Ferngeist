package com.tamimarafat.ferngeist.feature.chat.genui.chart

import com.tamimarafat.ferngeist.core.model.SessionHint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartHintProviderTest {
    @Test
    fun the_shipped_hint_is_a_body_that_round_trips_through_the_frame() {
        val hint = ChartHintProvider().hint

        assertTrue(hint.isNotBlank())
        assertEquals("", SessionHint.strip(SessionHint.wrap(hint)))
        assertEquals("hello", SessionHint.strip("${SessionHint.wrap(hint)}\nhello"))
    }
}
