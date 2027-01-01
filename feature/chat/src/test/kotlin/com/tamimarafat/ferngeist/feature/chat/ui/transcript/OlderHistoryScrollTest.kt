package com.tamimarafat.ferngeist.feature.chat.ui.transcript

import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.agentclientprotocol.model.ContentBlock
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.feature.chat.ChatState
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownHost
import com.tamimarafat.ferngeist.feature.chat.ui.scroll.ChatScrollHandle
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OlderHistoryScrollTest {
    @get:Rule
    val compose = createComposeRule()

    private fun prompts(range: IntRange) =
        range.map { ChatMessage(id = "p$it", contentBlocks = listOf(ContentBlock.Text("turn $it"))) }

    private fun position(text: String) =
        compose
            .onNodeWithText(text)
            .fetchSemanticsNode()
            .positionInRoot.y

    private fun show(
        scroll: ChatScrollHandle,
        state: () -> ChatState,
    ) {
        compose.setContent {
            SharedTransitionLayout {
                ChatMessageList(
                    state = state(),
                    scroll = scroll,
                    appBarScrollConnection = object : NestedScrollConnection {},
                    renderedLastMessageId = state().messages.last().id,
                    listTopPadding = 0.dp,
                    listBottomPadding = { 0.dp },
                    onThoughtClick = {},
                    onToolCallClick = {},
                    host =
                        MarkdownHost(
                            artifacts = null,
                            images = null,
                            audio = null,
                            quote = null,
                            reply = null,
                            chips = null,
                        ),
                )
            }
        }
    }

    @Test
    fun `reaching the top shows the messages the window held back without a tap`() {
        val scroll = ChatScrollHandle(LazyListState())
        val state = ChatState(messages = prompts(0..119))
        show(scroll) { state }
        compose.waitForIdle()
        // Opening at the newest turn asks for nothing older.
        assertEquals(50, scroll.rows?.turns?.size)

        compose.runOnIdle { scroll.listState.requestScrollToItem(0) }
        compose.waitForIdle()

        assertEquals(100, scroll.rows?.turns?.size)
    }

    @Test
    fun `a page of older turns leaves the turn being read where it was`() {
        val scroll = ChatScrollHandle(LazyListState())
        var state by mutableStateOf(ChatState(messages = prompts(20..39), hasOlderHistory = true))
        show(scroll) { state }
        // The reader at the very top, on the load-older row.
        compose.runOnIdle { scroll.listState.requestScrollToItem(0) }
        compose.waitForIdle()
        val before = position("turn 20")

        state = state.copy(messages = prompts(0..19) + state.messages)
        compose.waitForIdle()

        assertEquals(before, position("turn 20"), 1f)
        // Every fetched turn is in the list, not held back by the local window.
        assertEquals(40, scroll.rows?.turns?.size)
    }
}
