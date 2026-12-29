package com.tamimarafat.ferngeist.feature.chat.ui.transcript.seam

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.ChatNotice
import com.tamimarafat.ferngeist.feature.chat.ChatState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NoticeAnnouncerTest {
    @get:Rule
    val compose = createComposeRule()

    private var state by mutableStateOf(ChatState())

    @Test
    fun `a notice is announced when it arrives, not when it loads with the chat`() {
        state = ChatState(isLoading = true)
        compose.setContent { NoticeAnnouncer(state) }

        compose.runOnIdle { state = ChatState(messages = listOf(notice("Old"))) }
        compose.onNodeWithContentDescription("Old", substring = true).assertDoesNotExist()

        compose.runOnIdle { state = state.copy(messages = state.messages + notice("Quota nearly exhausted")) }
        compose.onNodeWithContentDescription("Warning: Quota nearly exhausted").assertExists()
    }

    @Test
    fun `a new chat announces a notice sent while it is still being created`() {
        state = ChatState(isNewChat = true, awaitingHydration = true)
        compose.setContent { NoticeAnnouncer(state) }

        compose.runOnIdle { state = state.copy(messages = listOf(notice("Model changed"))) }
        compose.onNodeWithContentDescription("Warning: Model changed").assertExists()
    }

    private fun notice(title: String) =
        ChatMessage(id = title, role = ChatMessage.Role.SYSTEM, notice = ChatNotice(ChatNotice.WARNING, title))
}
