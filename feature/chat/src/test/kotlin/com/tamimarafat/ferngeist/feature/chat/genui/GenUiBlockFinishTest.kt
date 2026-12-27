package com.tamimarafat.ferngeist.feature.chat.genui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.adamglin.compose.markdown.core.api.MarkdownEngine
import com.adamglin.compose.markdown.core.dialect.MarkdownDialect
import com.tamimarafat.ferngeist.feature.chat.MarkdownRenderedDocument
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownHost
import com.tamimarafat.ferngeist.feature.chat.markdown.ProvideMarkdownTheme
import com.tamimarafat.ferngeist.feature.chat.markdown.documentMarkdownTypography
import com.tamimarafat.ferngeist.feature.chat.ui.RenderedMarkdown
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A fence whose closing delimiter never arrives is still final once the turn ends: it must report
 * what it could not draw, never claim to be building forever. While the message streams, it stays
 * open even with no reveal (a reopened reply keeps its settled run). A malformed value drops its
 * own reply block.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GenUiBlockFinishTest {
    @get:Rule
    val compose = createComposeRule()
    private val host =
        MarkdownHost(
            artifacts = null,
            images = null,
            audio = null,
            quote = null,
            reply = null,
            chips = null,
            fences = FencePlacement(growing = true, replyFence = null, openFrom = 0),
        )

    @Test
    fun turnEndedMidFence_reportsTheUnrenderedReason() {
        // Settled text composes with no reveal; the message flag alone says the turn is over.
        compose.setContent {
            MaterialTheme {
                ProvideMarkdownTheme(documentMarkdownTypography()) {
                    GenUiBlock(source = TRUNCATED, closed = false, reveal = null, streaming = false)
                }
            }
        }

        compose.onAllNodesWithText("Building a view...").assertCountEquals(0)
        compose.onNodeWithText("missing-required").assertExists()
    }

    @Test
    fun fenceOverTheByteCap_drawsNothing() {
        // Multi-byte characters: under the cap in characters, over it in bytes.
        render("$REPLIES\npad = \"${"é".repeat(MAX_GENUI_SOURCE_BYTES / 2)}\"")

        compose.onAllNodesWithText("Show the diff").assertCountEquals(0)
    }

    @Test
    fun suggestedRepliesWithANonStringOption_drawsNoChips() {
        render(REPLIES_WITH_NUMBER)

        compose.onAllNodesWithText("Show the diff").assertCountEquals(0)
    }

    @Test
    fun streamingMidFence_reportsNoError() {
        var text by mutableStateOf(CHUNK_NO_ROOT)
        compose.setContent {
            MaterialTheme {
                val document = remember(text) { documentOf(text) }
                RenderedMarkdown(text = text, document = document, host = host, reveal = null)
            }
        }
        compose.onAllNodesWithText("parse-failed").assertCountEquals(0)

        // Still no root, still growing: finishing here would turn the rest of the fence into an error.
        compose.runOnIdle { text = CHUNK_STILL_NO_ROOT }

        compose.onAllNodesWithText("parse-failed").assertCountEquals(0)
    }

    private fun render(source: String) {
        compose.setContent {
            MaterialTheme {
                ProvideMarkdownTheme(documentMarkdownTypography()) {
                    GenUiBlock(
                        source = source,
                        closed = true,
                        reveal = null,
                        streaming = false,
                        onReply = {},
                    )
                }
            }
        }
    }

    private companion object {
        /** The turn died after `SuggestedReplies(`, so no closing delimiter can make this drawable. */
        const val TRUNCATED = "root = SuggestedReplies("

        const val REPLIES = """root = SuggestedReplies(["Show the diff"])"""
        const val REPLIES_WITH_NUMBER = """root = SuggestedReplies(["Show the diff", 3])"""

        const val CHUNK_NO_ROOT = "```openui\nroot = SuggestedReplies("
        const val CHUNK_STILL_NO_ROOT = "```openui\nroot = SuggestedReplies([\"Show the diff\""

        fun documentOf(text: String) =
            MarkdownRenderedDocument(
                MarkdownEngine(MarkdownDialect.GfmCompat)
                    .append(text)
                    .snapshot.document.blocks,
            )
    }
}
