package com.tamimarafat.ferngeist.feature.chat.genui.replies

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A tap on a suggested reply hands its text to the composer callback and nothing else.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReplyChipsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun tappingAChip_fillsTheDraftWithItsTextOnce() {
        val filled = mutableListOf<String>()
        compose.setContent {
            MaterialTheme { ReplyChips(REPLIES, onReply = { filled += it }) }
        }

        compose.onNodeWithText("Run the tests").performClick()

        assertEquals(listOf("Run the tests"), filled)
    }

    private companion object {
        const val REPLIES = "- Show the diff\n- Run the tests"
    }
}
