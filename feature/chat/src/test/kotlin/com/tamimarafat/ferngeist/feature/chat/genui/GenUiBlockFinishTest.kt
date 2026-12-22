package com.tamimarafat.ferngeist.feature.chat.genui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.adamglin.compose.markdown.core.api.MarkdownEngine
import com.adamglin.compose.markdown.core.dialect.MarkdownDialect
import com.tamimarafat.ferngeist.feature.chat.MarkdownRenderedDocument
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownHost
import com.tamimarafat.ferngeist.feature.chat.markdown.ProvideMarkdownTheme
import com.tamimarafat.ferngeist.feature.chat.markdown.documentMarkdownTypography
import com.tamimarafat.ferngeist.feature.chat.ui.RenderedMarkdown
import org.junit.Assert.assertEquals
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
 * own chart or reply block, and a map node's file opens through the fence's callback.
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
            drawsComponents = true,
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
    fun cardWrappedChart_drawsThroughTheChildrenSlot() {
        compose.setContent {
            MaterialTheme {
                ProvideMarkdownTheme(documentMarkdownTypography()) {
                    GenUiBlock(source = CARD_CHART, closed = true, reveal = null, streaming = false)
                }
            }
        }

        compose.onAllNodesWithContentDescription("Hide main series").assertCountEquals(1)
    }

    @Test
    fun fenceOverTheByteCap_drawsNothing() {
        // Multi-byte characters: under the cap in characters, over it in bytes.
        val source = CARD_CHART.replace("Benchmark runs", "é".repeat(MAX_GENUI_SOURCE_BYTES / 2))
        compose.setContent {
            MaterialTheme {
                ProvideMarkdownTheme(documentMarkdownTypography()) {
                    GenUiBlock(source = source, closed = true, reveal = null, streaming = false)
                }
            }
        }

        compose.onAllNodesWithContentDescription("Hide main series").assertCountEquals(0)
    }

    @Test
    fun chartWithAStringPoint_drawsNothing() {
        render(MALFORMED_CHART)

        compose.onAllNodesWithContentDescription("Hide a series").assertCountEquals(0)
    }

    @Test
    fun cardWithOneMalformedChart_stillDrawsTheValidChart() {
        render(MIXED_CARD)

        compose.onAllNodesWithContentDescription("Hide bad series").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Hide good series").assertCountEquals(1)
    }

    @Test
    fun archMap_drawsLabelsAndOpensTheNodesFile() {
        val opened = mutableListOf<Pair<List<String>, Int?>>()
        render(MAP, onOpenFile = { paths, line -> opened += paths to line })

        compose.onNodeWithText("app").assertIsDisplayed()
        compose.onNodeWithText("feature/chat").assertIsDisplayed()
        compose.onNodeWithText("app").performClick()
        compose.onNodeWithText("Open file").performClick()

        assertEquals(listOf(listOf("app/build.gradle.kts") to null), opened)
    }

    @Test
    fun suggestedRepliesWithANonStringOption_drawsNoChips() {
        render(REPLIES_WITH_NUMBER, isFinalBlock = true, onReply = {})

        compose.onAllNodesWithText("Show the diff").assertCountEquals(0)
    }

    @Test
    fun streamingMidFence_reportsNoError_andDrawsWhenItParses() {
        var text by mutableStateOf(CHUNK_NO_ROOT)
        compose.setContent {
            MaterialTheme {
                val document = remember(text) { documentOf(text) }
                RenderedMarkdown(text = text, document = document, host = host, reveal = null, streaming = true)
            }
        }
        compose.onAllNodesWithText("parse-failed").assertCountEquals(0)

        // Still no root, still growing: finishing here would turn the rest of the fence into an error.
        compose.runOnIdle { text = CHUNK_STILL_NO_ROOT }

        compose.onAllNodesWithText("parse-failed").assertCountEquals(0)

        compose.runOnIdle { text = CHUNK_CHART }

        compose.onAllNodesWithContentDescription("Hide a series").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Hide b series").assertCountEquals(1)
    }

    private fun render(
        source: String,
        isFinalBlock: Boolean = false,
        onReply: ((String) -> Unit)? = null,
        onOpenFile: ((List<String>, Int?) -> Unit)? = null,
    ) {
        compose.setContent {
            MaterialTheme {
                ProvideMarkdownTheme(documentMarkdownTypography()) {
                    GenUiBlock(
                        source = source,
                        closed = true,
                        reveal = null,
                        streaming = false,
                        isFinalBlock = isFinalBlock,
                        onReply = onReply,
                        onOpenFile = onOpenFile,
                    )
                }
            }
        }
    }

    private companion object {
        /** The turn died after `Card(`, so no closing delimiter can make this a drawable card. */
        const val TRUNCATED = "root = Card("

        const val MALFORMED_CHART =
            "root = Chart(\"line\", \"Latency\", [{name: \"a\", points: [" +
                "{label: \"Mon\", value: 1}, {label: \"Tue\", value: \"2\"}, {label: \"Wed\", value: 3}]}])"

        const val MIXED_CARD =
            "root = Card(\"Mixed\", [" +
                "Chart(\"line\", \"Bad\", [{name: \"bad\", points: [" +
                "{label: \"Mon\", value: 1}, {label: \"Tue\", value: \"2\"}]}]), " +
                "Chart(\"line\", \"Good\", [{name: \"good\", points: [{label: \"Mon\", value: 1}]}])])"

        const val MAP =
            "root = ArchMap(\"Checkout change\", [" +
                "{id: \"app\", label: \"app\", note: \"hosts the checkout\", path: \"app/build.gradle.kts\"}, " +
                "{id: \"chat\", label: \"feature/chat\", note: \"owns the sheet\"}], " +
                "[{from: \"app\", to: \"chat\", label: \"hosts\"}])"

        const val REPLIES_WITH_NUMBER = """root = SuggestedReplies(["Show the diff", 3])"""

        const val CHUNK_NO_ROOT = "```openui\nroot = Chart(\"line\""
        const val CHUNK_STILL_NO_ROOT = "```openui\nroot = Chart(\"line\", \"L\""
        const val CHUNK_CHART =
            "```openui\nroot = Chart(\"line\", \"L\", [{name: \"a\", points: [{label: \"M\", value: 1}]}, " +
                "{name: \"b\", points: [{label: \"M\", value: 2}]}])"

        const val CARD_CHART =
            "root = Card(\"Benchmark runs\", [Chart(\"bar\", \"Throughput\", " +
                "[{name: \"main\", points: [{label: \"b101\", value: 1}]}], \"req/s\")])"

        fun documentOf(text: String) =
            MarkdownRenderedDocument(
                MarkdownEngine(MarkdownDialect.GfmCompat)
                    .append(text)
                    .snapshot.document.blocks,
            )
    }
}
