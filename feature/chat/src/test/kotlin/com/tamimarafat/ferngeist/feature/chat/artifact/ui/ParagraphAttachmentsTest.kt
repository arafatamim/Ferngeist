package com.tamimarafat.ferngeist.feature.chat.artifact.ui

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import com.adamglin.compose.markdown.core.api.MarkdownEngine
import com.adamglin.compose.markdown.core.dialect.MarkdownDialect
import com.agentclientprotocol.model.ContentBlock
import com.tamimarafat.ferngeist.core.model.AssistantSegment
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.artifact.ChatArtifactStat
import com.tamimarafat.ferngeist.core.model.text
import com.tamimarafat.ferngeist.feature.chat.MarkdownRenderedDocument
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownHost
import com.tamimarafat.ferngeist.feature.chat.markdown.image.MAX_IMAGE_BYTES
import com.tamimarafat.ferngeist.feature.chat.ui.LocalWorkspaceFiles
import com.tamimarafat.ferngeist.feature.chat.ui.LocalWorkspaceRoot
import com.tamimarafat.ferngeist.feature.chat.ui.MessageBubble
import com.tamimarafat.ferngeist.feature.chat.ui.RenderedMarkdown
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException

/** Attachment cards as the transcript renders them: placement, shape, order, size, Download and retry. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ParagraphAttachmentsTest {
    @get:Rule
    val compose = createComposeRule()

    private val opened = mutableListOf<String>()
    private val downloads = mutableListOf<Pair<String, String>>()
    private var failOpens = 0
    private val host =
        MarkdownHost(
            artifacts =
                ArtifactAccess(
                    open = { path ->
                        opened += path
                        if (failOpens-- > 0) throw IOException("gateway unreachable")
                    },
                    download = { path, name -> downloads += path to name },
                    stat = { paths ->
                        stats += paths
                        paths.map {
                            when {
                                "gone" in it -> ChatArtifactStat(null, "not_found")
                                "locked" in it -> ChatArtifactStat(null, "forbidden")
                                "huge" in it -> ChatArtifactStat(MAX_IMAGE_BYTES + 1L, null)
                                else -> ChatArtifactStat(2048, null)
                            }
                        }
                    },
                    thumbnail = { path, _ ->
                        thumbnails += path
                        ImageBitmap(400, 200)
                    },
                    openFile = { _, _ -> },
                ),
            images = null,
            audio = null,
            quote = null,
            reply = null,
            chips = null,
        )
    private val stats = mutableListOf<List<String>>()
    private val thumbnails = mutableListOf<String>()

    @Test
    fun `one stat call sizes each card, marks an unreadable file and drops a missing one`() {
        show("See /tmp/a.pdf, /tmp/locked.pdf and [old](/tmp/gone.pdf)")
        compose.waitForIdle()

        compose.onNodeWithText("PDF · 2", substring = true, useUnmergedTree = true).assertExists()
        compose.onNodeWithText("Unavailable. Tap to retry.", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("gone.pdf").assertDoesNotExist()
        assertEquals(listOf(listOf("/tmp/a.pdf", "/tmp/locked.pdf", "/tmp/gone.pdf")), stats)
        assertEquals("nothing is read until a tap", emptyList<String>(), opened)
    }

    @Test
    fun `cards follow their own paragraph, square and in reference order, without source files`() {
        show("First /tmp/b.pdf, src/A.kt and /tmp/a.pdf.\n\nSecond [clip](/tmp/c.mp4)", width = 400)

        val first = compose.onNodeWithText("First", substring = true, useUnmergedTree = true).getUnclippedBoundsInRoot()
        val second =
            compose
                .onNodeWithText(
                    "Second",
                    substring = true,
                    useUnmergedTree = true,
                ).getUnclippedBoundsInRoot()
        val b = card("b.pdf")
        val a = card("a.pdf")
        val c = card("c.mp4")

        assertTrue("b.pdf sits below its paragraph", b.top >= first.bottom && b.bottom <= second.top)
        assertTrue("a.pdf follows b.pdf on the same row", a.left > b.left && a.top == b.top)
        assertTrue("c.mp4 sits below the second paragraph", c.top >= second.bottom)
        listOf(a, b, c).forEach { assertEquals("square", it.width.value, it.height.value, 0.5f) }
        compose.onNodeWithContentDescription("A.kt").assertDoesNotExist()
    }

    @Test
    fun `a card shrinks to stay square in a narrow column`() {
        show("See /tmp/a.pdf", width = 96)

        val a = card("a.pdf")

        assertTrue("fits the column: ${a.width}", a.width.value <= 96f)
        assertEquals(a.width.value, a.height.value, 0.5f)
    }

    @Test
    fun `long press and the accessibility action both download the card's file`() {
        show("See [clip](/tmp/rec/clip.mp4)")

        compose.onNodeWithContentDescription("clip.mp4").performTouchInput { longClick() }
        compose.onNodeWithText("Download").performClick()
        compose.onNodeWithContentDescription("clip.mp4").performCustomAccessibilityActionWithLabel("Download")

        assertEquals(List(2) { "/tmp/rec/clip.mp4" to "clip.mp4" }, downloads)
    }

    @Test
    fun `a failed open shows unavailable and a retry reads the same file`() {
        failOpens = 1
        show("See /tmp/a.pdf")

        compose.onNodeWithContentDescription("a.pdf").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Unavailable. Tap to retry.", useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription("a.pdf").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Unavailable. Tap to retry.", useUnmergedTree = true).assertDoesNotExist()
        assertEquals(listOf("/tmp/a.pdf", "/tmp/a.pdf"), opened)
    }

    @Test
    fun `an image within the cap is fetched before any tap and enlarged to its own shape`() {
        show("See /tmp/shot.png and /tmp/a.pdf", width = 600)
        compose.waitForIdle()

        val shot = card("shot.png")
        val pdf = card("a.pdf")
        assertEquals(listOf("/tmp/shot.png"), thumbnails)
        assertTrue("wider than a plain card: ${shot.width}", shot.width > pdf.width)
        assertEquals("the image's 2:1 shape", shot.width.value / 2, shot.height.value, 0.5f)
        assertEquals("a preview is not an open", emptyList<String>(), opened)

        compose.onNodeWithContentDescription("shot.png").performClick()
        compose.waitForIdle()
        assertEquals(listOf("/tmp/shot.png"), opened)
    }

    @Test
    fun `an image over the cap stays a plain square card and is never fetched`() {
        show("See /tmp/huge.png")
        compose.waitForIdle()

        val huge = card("huge.png")
        assertEquals("square", huge.width.value, huge.height.value, 0.5f)
        assertEquals(emptyList<String>(), thumbnails)
    }

    private fun card(name: String) = compose.onNodeWithContentDescription(name).getUnclippedBoundsInRoot()

    @Test
    fun `a later resource link keeps each earlier paragraph card without duplicating mentions`() {
        val message =
            mutableStateOf(
                ChatMessage(
                    role = ChatMessage.Role.ASSISTANT,
                    isStreaming = true,
                    segments =
                        persistentListOf(
                            AssistantSegment(
                                id = "prose",
                                contentBlock =
                                    ContentBlock.Text(
                                        """
                                        |First /tmp/report.pdf and /tmp/report.pdf.
                                        |
                                        |Second /tmp/report.pdf.
                                        |
                                        |Done.
                                        """.trimMargin(),
                                    ),
                            ),
                        ),
                ),
            )
        showAssistant { message.value }
        compose.onAllNodesWithContentDescription("report.pdf").assertCountEquals(2)

        compose.runOnIdle {
            message.value =
                message.value.copy(
                    segments =
                        message.value.segments.adding(
                            AssistantSegment(
                                kind = AssistantSegment.Kind.RESOURCE_LINK,
                                contentBlock = ContentBlock.ResourceLink("Linked report", "file:///tmp/report.pdf"),
                            ),
                        ),
                )
        }

        compose.onNodeWithContentDescription("Linked report").assertExists()
        compose.onAllNodesWithContentDescription("report.pdf").assertCountEquals(2)
    }

    private fun showAssistant(
        workspace: Map<String, List<String>>? = null,
        message: () -> ChatMessage,
    ) {
        compose.setContent {
            val snapshot = message()
            val documents =
                snapshot.segments
                    .filter { it.kind == AssistantSegment.Kind.MESSAGE }
                    .associate { segment ->
                        val blocks =
                            MarkdownEngine(MarkdownDialect.GfmCompat)
                                .append(segment.text)
                                .snapshot.document.blocks
                        segment.id to MarkdownRenderedDocument(blocks)
                    }
            CompositionLocalProvider(
                LocalWorkspaceRoot provides "/home/u/app",
                LocalWorkspaceFiles provides workspace,
            ) {
                MessageBubble(
                    message = snapshot,
                    markdownDocuments = documents.toPersistentMap(),
                    showStreamingIndicator = false,
                    turnSegments = null,
                    onThoughtClick = {},
                    onToolCallClick = {},
                    modifier = Modifier.width(400.dp),
                    host = host,
                    rails = null,
                )
            }
        }
    }

    private fun show(
        markdown: String,
        width: Int = 320,
    ) {
        val blocks =
            MarkdownEngine(MarkdownDialect.GfmCompat)
                .append(markdown)
                .snapshot.document.blocks
        compose.setContent {
            CompositionLocalProvider(LocalWorkspaceRoot provides "/home/u/app") {
                RenderedMarkdown(
                    text = markdown,
                    document = MarkdownRenderedDocument(blocks),
                    modifier = Modifier.width(width.dp),
                    host = host,
                )
            }
        }
    }
}
