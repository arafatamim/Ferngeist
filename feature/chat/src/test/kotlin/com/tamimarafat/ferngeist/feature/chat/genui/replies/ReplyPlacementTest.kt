package com.tamimarafat.ferngeist.feature.chat.genui.replies

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.adamglin.compose.markdown.core.api.MarkdownEngine
import com.adamglin.compose.markdown.core.dialect.MarkdownDialect
import com.agentclientprotocol.model.ContentBlock
import com.agentclientprotocol.model.ToolCallStatus
import com.agentclientprotocol.model.ToolKind
import com.tamimarafat.ferngeist.core.model.AssistantSegment
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.ToolCallDisplay
import com.tamimarafat.ferngeist.core.model.text
import com.tamimarafat.ferngeist.feature.chat.MarkdownRenderedDocument
import com.tamimarafat.ferngeist.feature.chat.genui.fencePlacement
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownBlocksLazy
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownHost
import com.tamimarafat.ferngeist.feature.chat.markdown.ProvideMarkdownTheme
import com.tamimarafat.ferngeist.feature.chat.markdown.documentMarkdownTypography
import com.tamimarafat.ferngeist.feature.chat.ui.MessageBubble
import com.tamimarafat.ferngeist.feature.chat.ui.RenderedMarkdown
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentMap
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Chips are for the end of a response. A fence followed by more text, or an earlier one before a
 * second, offers nothing: the option to press would otherwise sit mid-answer while the reply keeps
 * going. The same holds across a turn's segments and replies — only the turn's final message can
 * end with chips — and nothing draws while that message still grows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReplyPlacementTest {
    private val host =
        MarkdownHost(artifacts = null, images = null, audio = null, quote = null, reply = {}, chips = null)

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun fenceLastInTheDocument_drawsChips() {
        render(FINAL_REPLY)

        compose.onNodeWithText("Show the diff").assertExists()
    }

    @Test
    fun textAfterTheFence_drawsNothing() {
        render(TRAILING_TEXT_REPLY)

        compose.onAllNodesWithText("Show the diff").assertCountEquals(0)
    }

    @Test
    fun twoReplyFences_drawOnlyTheLast() {
        render(TWO_FENCES_REPLY)

        compose.onAllNodesWithText("First option").assertCountEquals(0)
        compose.onNodeWithText("Last option").assertExists()
    }

    @Test
    fun streamingMessage_drawsNothingEvenWithAFinalFence() {
        render(FINAL_REPLY, streaming = true)

        compose.onAllNodesWithText("Show the diff").assertCountEquals(0)
    }

    @Test
    fun fenceInAnEarlierSegmentOfTheTurn_drawsNothing() {
        showMessage(
            messageOf(
                textSegment("lead", "Done."),
                toolSegment("call-1"),
                textSegment("reply", FINAL_REPLY),
                toolSegment("call-2"),
            ),
            turnCloses = true,
        )

        compose.onAllNodesWithText("Show the diff").assertCountEquals(0)
    }

    @Test
    fun fenceInTheFinalSegmentOfTheTurn_drawsChips() {
        showMessage(
            messageOf(
                textSegment("lead", "Done."),
                toolSegment("call-1"),
                textSegment("reply", FINAL_REPLY),
            ),
            turnCloses = true,
        )

        compose.onNodeWithText("Show the diff").assertExists()
    }

    @Test
    fun fenceAtTheEndOfAnEarlierReplyMessage_drawsNothing() {
        showMessage(messageOf(textSegment("reply", FINAL_REPLY)), turnCloses = false)

        compose.onAllNodesWithText("Show the diff").assertCountEquals(0)
    }

    @Test
    fun withoutAComposer_drawsNothing() {
        render(FINAL_REPLY, host = host.copy(reply = null))

        compose.onAllNodesWithText("Show the diff").assertCountEquals(0)
    }

    @Test
    fun toolCallDetails_showTheFenceAsSource() {
        compose.setContent {
            MaterialTheme {
                RenderedMarkdown(text = FINAL_REPLY, document = documentOf(FINAL_REPLY), host = host)
            }
        }

        compose.onNodeWithText("- Show the diff", substring = true).assertExists()
    }

    @Test
    fun filePreview_showsTheFenceAsSource() {
        compose.setContent {
            MaterialTheme {
                MarkdownBlocksLazy(documentOf(FINAL_REPLY).blocks, documentMarkdownTypography())
            }
        }

        compose.onNodeWithText("- Show the diff", substring = true).assertExists()
    }

    private fun render(
        text: String,
        streaming: Boolean = false,
        host: MarkdownHost = this.host,
    ) {
        val document = documentOf(text)
        val fences = fencePlacement(document.blocks, growing = streaming, endsReply = true)
        compose.setContent {
            MaterialTheme {
                ProvideMarkdownTheme(documentMarkdownTypography()) {
                    RenderedMarkdown(
                        text = text,
                        document = document,
                        host = host.copy(fences = fences),
                        reveal = null,
                    )
                }
            }
        }
    }

    private fun showMessage(
        message: ChatMessage,
        turnCloses: Boolean,
    ) {
        val documents = documentsOf(message)
        compose.setContent {
            MaterialTheme {
                MessageBubble(
                    message = message,
                    markdownDocuments = documents,
                    showStreamingIndicator = false,
                    turnSegments = message.segments.takeIf { turnCloses },
                    onThoughtClick = {},
                    onToolCallClick = {},
                    host = host,
                    rails = null,
                )
            }
        }
    }

    private fun messageOf(vararg segments: AssistantSegment) =
        ChatMessage(
            role = ChatMessage.Role.ASSISTANT,
            segments = persistentListOf(*segments),
        )

    private fun textSegment(
        id: String,
        text: String,
    ) = AssistantSegment(id = id, kind = AssistantSegment.Kind.MESSAGE, contentBlock = ContentBlock.Text(text))

    private fun toolSegment(id: String) =
        AssistantSegment(
            id = id,
            kind = AssistantSegment.Kind.TOOL_CALL,
            toolCall =
                ToolCallDisplay(
                    title = "read src/app.kt",
                    kind = ToolKind.READ,
                    status = ToolCallStatus.COMPLETED,
                ),
        )

    /** Each run's document is keyed by its first segment id, which is the id used here. */
    private fun documentsOf(message: ChatMessage): ImmutableMap<String, MarkdownRenderedDocument> =
        message.segments
            .filter { it.kind == AssistantSegment.Kind.MESSAGE }
            .associate { it.id to documentOf(it.text) }
            .toPersistentMap()

    private companion object {
        const val FINAL_REPLY =
            """Done.

```replies
- Show the diff
```
"""

        const val TRAILING_TEXT_REPLY =
            """Done.

```replies
- Show the diff
```

One more thought.
"""

        const val TWO_FENCES_REPLY =
            """```replies
- First option
```

Between them.

```replies
- Last option
```
"""

        fun documentOf(text: String) =
            MarkdownRenderedDocument(
                MarkdownEngine(MarkdownDialect.GfmCompat)
                    .append(text)
                    .snapshot.document.blocks,
            )
    }
}
