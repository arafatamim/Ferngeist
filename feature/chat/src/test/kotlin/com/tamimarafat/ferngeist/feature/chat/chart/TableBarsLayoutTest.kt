package com.tamimarafat.ferngeist.feature.chat.chart

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import com.tamimarafat.ferngeist.feature.chat.IncrementalMarkdown
import com.tamimarafat.ferngeist.feature.chat.genui.fencePlacement
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownBlocks
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Bars carry no text, so these tests look for their colour. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TableBarsLayoutTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun finishedReply_drawsBarsInProportion() {
        val widths = barWidths(TABLE)

        assertEquals(3, widths.size)
        assertEquals(widths[0] / 2f, widths[1].toFloat(), 1f)
        assertEquals(widths[0] / 4f, widths[2].toFloat(), 1f)
    }

    @Test
    fun tableStillArriving_drawsNoBars() {
        assertTrue(barWidths(TABLE, streaming = true).isEmpty())
        assertTrue(barWidths("- Findings:\n\n" + TABLE.prependIndent("  "), streaming = true).isEmpty())
    }

    @Test
    fun tableFollowedByMoreText_drawsBarsWhileTheReplyStreams() {
        assertEquals(3, barWidths("$TABLE\n\nNext", streaming = true).size)
        assertEquals(
            3,
            barWidths(
                listOf("- Findings:", TABLE.prependIndent("  "), "Next").joinToString("\n\n"),
                streaming = true,
            ).size,
        )
    }

    @Test
    fun outsideTheTranscript_drawsNoBars() {
        assertTrue(barWidths(TABLE, transcript = false).isEmpty())
    }

    @Test
    fun tableThatScrollsSideways_stillDrawsBars() {
        val evidence = "A sentence of evidence that is much too long for a phone, and then some more of it."
        val wide = TABLE.lines().mapIndexed { row, line -> line + if (row == 1) " - |" else " $evidence |" }

        assertEquals(3, barWidths(wide.joinToString("\n")).size)
    }

    @Test
    fun headerWiderThanItsColumn_leavesRoomForTheBars() {
        val header = "Findings that the last full run reported in every module"

        assertEquals(3, barWidths(TABLE.replace("Findings", header)).size)
    }

    @Test
    fun numberTooLongForItsColumn_staysClearOfItsBar() {
        val number = "1234567890".repeat(4)
        val rows = listOf(number, "2$number", "3$number").joinToString("\n") { "| m${it.first()} | $it |" }
        assertEquals(3, barWidths("| Module | Findings |\n|---|---|\n$rows").size)

        val textEnd =
            compose
                .onAllNodesWithText(number)
                .fetchSemanticsNodes()
                .single { it.layoutInfo.isPlaced }
                .boundsInRoot.right
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        val bar = BAR.toArgb()
        val barStart =
            (0 until pixels.width).first { x -> (0 until pixels.height).any { y -> pixels[x, y].toArgb() == bar } }
        assertTrue("the number ends at $textEnd, past the bar at $barStart", textEnd <= barStart)
    }

    /** The pixel width of each bar, top to bottom. */
    private fun barWidths(
        markdown: String,
        streaming: Boolean = false,
        transcript: Boolean = true,
    ): List<Int> {
        val blocks = IncrementalMarkdown().apply { update(markdown) }.document.blocks
        val fences = fencePlacement(blocks, growing = streaming, endsReply = true).takeIf { transcript }
        content.value = { MarkdownBlocks(blocks = blocks, host = HOST.copy(fences = fences)) }
        if (!shown) {
            shown = true
            compose.setContent {
                MaterialTheme(colorScheme = lightColorScheme(primary = BAR)) { content.value() }
            }
        }
        compose.waitForIdle()
        val pixels = compose.onRoot().captureToImage().toPixelMap()
        val bar = BAR.toArgb()
        val barPixels = List(pixels.height) { y -> (0 until pixels.width).count { x -> pixels[x, y].toArgb() == bar } }
        return barPixels.runs()
    }

    /** The widest value of each run of non-zero rows. */
    private fun List<Int>.runs(): List<Int> =
        fold(listOf(0)) { runs, width ->
            when {
                width > 0 -> runs.dropLast(1) + maxOf(runs.last(), width)
                runs.last() > 0 -> runs + 0
                else -> runs
            }
        }.filter { it > 0 }

    private val content = mutableStateOf<@Composable () -> Unit>({})
    private var shown = false

    private companion object {
        val BAR = Color(0xFFFF00FF)
        val HOST = MarkdownHost(artifacts = null, images = null, audio = null, quote = null, reply = null, chips = null)
        val TABLE =
            """
            | Module | Findings |
            |---|---|
            | chat | 160 |
            | git | 80 |
            | app | 40 |
            """.trimIndent()
    }
}
