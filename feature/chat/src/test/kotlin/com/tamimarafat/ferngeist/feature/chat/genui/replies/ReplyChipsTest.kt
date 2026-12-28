package com.tamimarafat.ferngeist.feature.chat.genui.replies

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.core.common.ui.motion.rememberPressShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A tap on a suggested reply sends it; a long press only drafts it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReplyChipsTest {
    @get:Rule
    val compose = createComposeRule()

    private val sent = mutableListOf<String>()
    private val drafted = mutableListOf<String>()

    @Test
    fun tappingAChip_sendsItsTextOnce() {
        showChips()

        compose.onNodeWithText("Run the tests").performClick()

        assertEquals(listOf("Run the tests"), sent)
        assertEquals(emptyList<String>(), drafted)
    }

    @Test
    fun longPressingAChip_draftsItInsteadOfSending() {
        showChips()

        compose.onNodeWithText("Run the tests").performTouchInput { longClick() }

        assertEquals(listOf("Run the tests"), drafted)
        assertEquals(emptyList<String>(), sent)
    }

    private fun showChips() {
        compose.setContent {
            MaterialTheme { ReplyChips(REPLIES, onSend = { sent += it }, onDraft = { drafted += it }) }
        }
    }

    /** A clickable Surface restarts its ripple for every new shape, so a press must not make one. */
    @Test
    fun pressing_tightensTheCornersOfOneShape() {
        val interactions = MutableInteractionSource()
        val shapes = mutableListOf<Shape>()
        compose.setContent {
            MaterialTheme { shapes += rememberPressShape(RoundedCornerShape(20.dp), interactions) }
        }

        fun cornerRadius(): Float {
            val outline = shapes.first().createOutline(Size(100f, 100f), LayoutDirection.Ltr, compose.density)
            return (outline as Outline.Rounded).roundRect.topLeftCornerRadius.x
        }
        val resting = cornerRadius()
        compose.runOnIdle { interactions.tryEmit(PressInteraction.Press(Offset.Zero)) }
        compose.waitForIdle()

        assertTrue(cornerRadius() < resting)
        assertEquals(1, shapes.distinct().size)
    }

    @Test
    fun aWrappedLabel_isNoWiderThanItsLongestLine() = assertLabelHugsItsLines(chipsWidth = 360.dp)

    @Test
    fun aCutOffLabel_isNoWiderThanItsLongestLine() = assertLabelHugsItsLines(chipsWidth = 200.dp)

    private fun assertLabelHugsItsLines(chipsWidth: Dp) {
        compose.setContent {
            MaterialTheme {
                ReplyChips("- $LONG_REPLY", onSend = {}, onDraft = {}, modifier = Modifier.width(chipsWidth))
            }
        }

        val label = compose.onNodeWithText(LONG_REPLY, useUnmergedTree = true)
        val layouts = mutableListOf<TextLayoutResult>()
        label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { val _ = it(layouts) }
        val lines = layouts.single()
        val longest = (0 until lines.lineCount).maxOf { lines.getLineRight(it) - lines.getLineLeft(it) }
        val labelWidth = label.fetchSemanticsNode().size.width

        assertEquals(2, lines.lineCount)
        assertEquals(longest, labelWidth.toFloat(), 1f)
    }

    private companion object {
        const val REPLIES = "- Show the diff\n- Run the tests"
        const val LONG_REPLY = "Show me the diff of your changes only, internationalisation"
    }
}
