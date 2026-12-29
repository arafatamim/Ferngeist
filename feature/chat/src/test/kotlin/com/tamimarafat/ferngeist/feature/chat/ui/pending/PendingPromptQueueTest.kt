package com.tamimarafat.ferngeist.feature.chat.ui.pending

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.agentclientprotocol.model.ContentBlock
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.MessageDeliveryStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A prompt swiped sideways, or delivered with no flight, leaves by fading. The fade is
 * invisible to semantics, so these read how much of the screen the bubble still paints.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3ExpressiveApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w480dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PendingPromptQueueTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var messages by mutableStateOf(listOf(queued("c-1")))
    private val forced = mutableListOf<String>()
    private val removed = mutableListOf<String>()

    @Test
    fun swipingUp_sendsAndHoldsAboveItsRow_thenReturnsAPromptStillPending() {
        showQueue()
        val resting = ink()
        val top = firstInkedRow()

        swipeUp(80f)
        assertEquals(listOf("c-1"), forced)
        compose.mainClock.advanceTimeBy(600)
        assertTrue("dropped back before it was sent", firstInkedRow() < top - 40)
        assertEquals("faded while it waits", resting, ink(), resting * 0.02f)

        compose.mainClock.advanceTimeBy(3000)
        assertEquals("a refused prompt must return to its row", top, firstInkedRow())
    }

    @Test
    fun swipingUp_paintsTheLiftedBubbleAboveItsRow() {
        showQueue()
        val top = firstInkedRow()

        compose.onNodeWithText(PROMPT).performTouchInput {
            down(center)
            repeat(4) { moveBy(Offset(0f, -10.dp.toPx())) }
        }
        compose.mainClock.advanceTimeByFrame()

        assertTrue("cut off at the strip's edge", firstInkedRow() < top - 10)
        assertEquals(emptyList<String>(), forced)
    }

    @Test
    fun aSlowShortSwipeUp_springsBackWithoutSending() {
        showQueue()
        val resting = ink()

        swipeUp(35f)
        compose.mainClock.advanceTimeBy(2000)

        assertEquals(emptyList<String>(), forced)
        assertEquals(resting, ink(), resting * 0.02f)
    }

    @Test
    fun swipingSideways_fadesOutBeforeItIsRemoved() {
        showQueue()
        val resting = ink()

        compose.onNodeWithText(PROMPT).performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(-12.dp.toPx(), 0f), delayMillis = 32) }
            up()
        }
        var last = resting
        while (removed.isEmpty()) {
            last = ink()
            compose.mainClock.advanceTimeByFrame()
        }

        assertEquals("c-1", removed.first())
        assertTrue("cut out at $last of $resting", last < resting * 0.1f)
    }

    @Test
    fun aDeliveredPrompt_fadesInsteadOfVanishing_andLeavesNoHeight() {
        showQueue()
        val resting = ink()

        compose.runOnUiThread { messages = emptyList() }
        val leaving =
            List(30) {
                compose.mainClock.advanceTimeByFrame()
                ink() / resting
            }
        compose.mainClock.advanceTimeBy(2000)

        assertTrue("no frame between full and gone: $leaving", leaving.any { it in 0.1f..0.9f })
        assertEquals(0f, ink(), 0f)
        compose.onNodeWithText(PROMPT).assertDoesNotExist()
        assertEquals(0, restingHeight)
    }

    @Test
    fun aPromptThatSendsNow_showsOnlyIfItIsStillHereAfterAMoment() {
        messages = emptyList()
        showQueue(sendsNow = true)

        compose.runOnUiThread { messages = listOf(queued("c-2")) }
        compose.mainClock.advanceTimeBy(200)
        assertEquals("flashed on its way past", 0f, ink(), 0f)

        compose.mainClock.advanceTimeBy(1000)
        assertTrue("a stuck prompt must not stay hidden", ink() > 0f)
    }

    private var restingHeight = -1

    private fun showQueue(sendsNow: Boolean = false) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MaterialExpressiveTheme {
                Box(Modifier.fillMaxSize().background(Color.White), contentAlignment = Alignment.Center) {
                    PendingPromptQueue(
                        messages = messages,
                        sendsNow = sendsNow,
                        onRetryMessage = {},
                        onForceSendMessage = { forced += it },
                        onRemoveMessage = { removed += it },
                        onRestingHeight = { restingHeight = it },
                        audioPlaybackController = null,
                        quoteSelection = null,
                    )
                }
            }
        }
        compose.mainClock.advanceTimeBy(1000)
    }

    /** Drags up by [dp], slowly enough that only the distance can send it. */
    private fun swipeUp(dp: Float) =
        compose.onNodeWithText(PROMPT).performTouchInput {
            val slop = viewConfiguration.touchSlop
            down(center)
            moveBy(Offset(0f, -slop), delayMillis = 32)
            repeat(20) { moveBy(Offset(0f, -dp.dp.toPx() / 20), delayMillis = 32) }
            up()
        }

    /** How far the screen is from blank, summed over its pixels. */
    private fun ink(): Float {
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        var total = 0f
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) total += pixels[x, y].ink()
        return total
    }

    private fun firstInkedRow(): Int {
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        return (0 until pixels.height).first { y -> (0 until pixels.width).any { pixels[it, y].ink() > 0.05f } }
    }

    private fun Color.ink() = 3f - red - green - blue

    private fun queued(id: String) =
        ChatMessage(
            id = id,
            role = ChatMessage.Role.USER,
            contentBlocks = listOf(ContentBlock.Text(PROMPT)),
            status = MessageDeliveryStatus.QUEUED,
            clientId = id,
        )

    private companion object {
        const val PROMPT = "Ship the transcript scroll fix tonight."
    }
}
