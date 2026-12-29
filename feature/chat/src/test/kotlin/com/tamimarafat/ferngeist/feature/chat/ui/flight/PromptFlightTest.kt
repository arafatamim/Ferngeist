package com.tamimarafat.ferngeist.feature.chat.ui.flight

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.agentclientprotocol.model.ContentBlock
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.MessageDeliveryStatus
import com.tamimarafat.ferngeist.feature.chat.genui.replies.ReplyChips
import com.tamimarafat.ferngeist.feature.chat.ui.UserMessageBubble
import com.tamimarafat.ferngeist.feature.chat.ui.pending.PendingPromptQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Where a sent prompt is painted, frame by frame, between its source and its transcript bubble. */
@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3ExpressiveApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w480dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PromptFlightTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val flights = PromptFlights()
    private var pending by mutableStateOf(emptyList<ChatMessage>())
    private var delivered by mutableStateOf<ChatMessage?>(null)

    @Test
    fun aTappedReply_fliesFromItsChipToTheBubble() {
        show()
        val chip = inkedRows().first()

        compose.onNodeWithContentDescription(PROMPT, substring = true).performClick()
        compose.runOnUiThread {
            flights.depart("c-1", flights.takeStaged())
            delivered = message(MessageDeliveryStatus.SENT)
        }

        assertFliesUpFrom(chip)
    }

    @Test
    fun aSwipedPrompt_fliesFromWhereItWasLetGo() {
        pending = listOf(message(MessageDeliveryStatus.QUEUED))
        show(chips = false)
        val row = inkedRows().first()
        compose.onNodeWithText(PROMPT).performTouchInput {
            down(center)
            moveBy(Offset(0f, -viewConfiguration.touchSlop), delayMillis = 32)
            repeat(20) { moveBy(Offset(0f, -5.dp.toPx()), delayMillis = 32) }
            up()
        }
        compose.mainClock.advanceTimeBy(300)
        val released = inkedRows().first()
        assertTrue("not lifted: $row -> $released", released < row - 80)

        deliverPending()

        assertFliesUpFrom(released)
    }

    @Test
    fun withAnimationsOff_theBubbleAppearsInPlace() {
        flights.enabled = false
        pending = listOf(message(MessageDeliveryStatus.QUEUED))
        show(chips = false)

        deliverPending()
        // The second frame is the first to show the delivery; a flight takes dozens.
        val tops =
            List(2) {
                compose.mainClock.advanceTimeByFrame()
                inkedRows().first()
            }

        assertEquals(BUBBLE_TOP, tops.last())
    }

    @Test
    fun aSentDraft_staysInViewUntilItsBubbleShows_butNotForGood() {
        val typed = PromptSource()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Box(Modifier.fillMaxSize().background(Color.White)) {
                Text(
                    PROMPT,
                    color = Color.Transparent,
                    onTextLayout = { typed.layout = it },
                    modifier = Modifier.padding(top = 300.dp).onPlaced { typed.text = it },
                )
                PromptFlightOverlay(flights, Modifier.matchParentSize())
            }
        }
        compose.mainClock.advanceTimeByFrame()
        assertEquals(emptyList<Int>(), inkedRows())

        compose.runOnUiThread { flights.depart("c-1", typed.departure()) }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(300)
        assertEquals("left a gap where it was typed", 290, inkedRows().firstOrNull())

        compose.mainClock.advanceTimeBy(1000)
        assertEquals("a prompt that never lands must not hang on screen", emptyList<Int>(), inkedRows())
    }

    private fun deliverPending() =
        compose.runOnUiThread {
            pending = emptyList()
            delivered = message(MessageDeliveryStatus.SENT)
        }

    /** One copy, starting at [start], moving without a jump, and at rest exactly in its bubble. */
    private fun assertFliesUpFrom(start: Int) {
        val tops =
            List(60) {
                compose.mainClock.advanceTimeByFrame()
                inkedRows().firstOrNull()
            }.filterNotNull()
        assertTrue("left from ${tops.first()}, not $start", tops.first() in start - 20..start + 20)
        val midway = (start + BUBBLE_TOP) / 2
        assertTrue("never seen on the way: $tops", tops.any { it in midway - 60..midway + 60 })
        assertTrue("jumped: $tops", tops.zipWithNext().all { (from, to) -> from - to < (start - BUBBLE_TOP) / 3 })
        assertEquals("$tops", BUBBLE_TOP, tops.last())
    }

    private fun show(chips: Boolean = true) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialExpressiveTheme {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    delivered?.let { message ->
                        Box(Modifier.align(Alignment.TopEnd).padding(top = BUBBLE_TOP.dp, end = 16.dp)) {
                            PromptLanding(flights, message.clientId, waits = false) { Bubble(message) }
                        }
                    }
                    Box(Modifier.align(Alignment.BottomEnd).padding(bottom = 100.dp, end = 16.dp)) {
                        if (chips) ReplyChips("- $PROMPT", onSend = {}, onDraft = {}, flights = flights)
                        PendingPromptQueue(
                            messages = pending,
                            sendsNow = false,
                            onRetryMessage = {},
                            onForceSendMessage = {},
                            onRemoveMessage = {},
                            onRestingHeight = {},
                            audioPlaybackController = null,
                            quoteSelection = null,
                            flights = flights,
                        )
                    }
                    PromptFlightOverlay(flights, Modifier.matchParentSize())
                }
            }
        }
        compose.mainClock.advanceTimeBy(1000)
    }

    @Composable
    private fun Bubble(message: ChatMessage) =
        UserMessageBubble(
            message = message,
            onRetryMessage = null,
            onImageClick = {},
            artifactHost = null,
            audioPlaybackController = null,
            quoteSelection = null,
        )

    private fun inkedRows(): List<Int> {
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        return (0 until pixels.height).filter { y ->
            (0 until pixels.width).any { x -> pixels[x, y].let { 3f - it.red - it.green - it.blue } > 0.05f }
        }
    }

    private fun message(status: MessageDeliveryStatus) =
        ChatMessage(
            id = "c-1",
            role = ChatMessage.Role.USER,
            contentBlocks = listOf(ContentBlock.Text(PROMPT)),
            status = status,
            clientId = "c-1",
        )

    private companion object {
        const val PROMPT = "Run the tests"
        const val BUBBLE_TOP = 60
    }
}
