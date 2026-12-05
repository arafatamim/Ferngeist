package com.tamimarafat.ferngeist.feature.chat.genui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.adamglin.compose.markdown.core.api.MarkdownEngine
import com.adamglin.compose.markdown.core.dialect.MarkdownDialect
import com.tamimarafat.ferngeist.feature.chat.MarkdownRenderedDocument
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
 * A fence whose closing delimiter never arrives is still final once the turn ends: it must draw or
 * report what it could not, never claim to be building forever. While the message streams, it stays
 * open even with no reveal (a reopened reply keeps its settled run).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GenUiBlockFinishTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun turnEndedMidFence_showsTheUnrenderedReasonInsteadOfBuilding() {
        // Settled text composes with no reveal; the message flag alone says the turn is over.
        compose.setContent {
            MaterialTheme {
                ProvideMarkdownTheme(documentMarkdownTypography()) {
                    GenUiBlock(source = TRUNCATED, closed = false, reveal = null, streaming = false)
                }
            }
        }

        compose.onAllNodesWithText("Building a view...").assertCountEquals(0)
        compose.onNodeWithText("missing-required, no-root").assertExists()
    }

    @Test
    fun streamingMidFenceWithoutReveal_keepsBuildingAndGrows() {
        var text by mutableStateOf(CHUNK_NO_ROOT)
        compose.setContent {
            MaterialTheme {
                val document = remember(text) { documentOf(text) }
                RenderedMarkdown(text = text, document = document, reveal = null, streaming = true)
            }
        }
        compose.onNodeWithText("Building a view...").assertExists()

        // Still no root, still growing: finishing here would turn the rest of the fence into an error.
        compose.runOnIdle { text = CHUNK_STILL_NO_ROOT }

        compose.onNodeWithText("Building a view...").assertExists()
        compose.onAllNodesWithText("parse-failed").assertCountEquals(0)

        compose.runOnIdle { text = CHUNK_CHART }

        compose.onAllNodesWithText("Building a view...").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Hide a series").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Hide b series").assertCountEquals(1)
    }

    private companion object {
        /** The turn died after `Card(`, so no closing delimiter can make this a drawable card. */
        const val TRUNCATED = "root = Card("

        const val CHUNK_NO_ROOT = "```openui\nroot = Chart(\"line\""
        const val CHUNK_STILL_NO_ROOT = "```openui\nroot = Chart(\"line\", \"L\""
        const val CHUNK_CHART =
            "```openui\nroot = Chart(\"line\", \"L\", [{name: \"a\", points: [{label: \"M\", value: 1}]}, " +
                "{name: \"b\", points: [{label: \"M\", value: 2}]}])"

        fun documentOf(text: String) =
            MarkdownRenderedDocument(
                MarkdownEngine(MarkdownDialect.GfmCompat)
                    .append(text)
                    .snapshot.document.blocks,
            )
    }
}
