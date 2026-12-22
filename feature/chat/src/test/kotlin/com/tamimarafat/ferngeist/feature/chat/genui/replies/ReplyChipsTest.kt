package com.tamimarafat.ferngeist.feature.chat.genui.replies

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.tamimarafat.ferngeist.feature.chat.genui.GenUiBlock
import com.tamimarafat.ferngeist.feature.chat.markdown.ProvideMarkdownTheme
import com.tamimarafat.ferngeist.feature.chat.markdown.documentMarkdownTypography
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A tap on a suggested reply fills the composer through the host callback and nothing else. The
 * callback's presence is the whole rule: a host without a composer, such as a file preview, draws
 * no chips rather than ones that cannot type.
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
            MaterialTheme {
                ProvideMarkdownTheme(documentMarkdownTypography()) {
                    GenUiBlock(
                        source = REPLIES,
                        closed = true,
                        reveal = null,
                        streaming = false,
                        isFinalBlock = true,
                        onReply = { filled += it },
                    )
                }
            }
        }

        compose.onNodeWithText("Run the tests").performClick()

        assertEquals(listOf("Run the tests"), filled)
    }

    @Test
    fun withoutAHost_noChipsDraw() {
        compose.setContent {
            MaterialTheme {
                ProvideMarkdownTheme(documentMarkdownTypography()) {
                    GenUiBlock(
                        source = REPLIES,
                        closed = true,
                        reveal = null,
                        streaming = false,
                        isFinalBlock = true,
                    )
                }
            }
        }

        compose.onAllNodesWithText("Show the diff").assertCountEquals(0)
    }

    private companion object {
        const val REPLIES = """root = SuggestedReplies(["Show the diff", "Run the tests"])"""
    }
}
