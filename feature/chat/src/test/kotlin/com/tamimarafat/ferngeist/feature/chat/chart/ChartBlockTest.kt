package com.tamimarafat.ferngeist.feature.chat.chart

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.tamimarafat.ferngeist.feature.chat.IncrementalMarkdown
import com.tamimarafat.ferngeist.feature.chat.genui.fencePlacement
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownBlocks
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownHost
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The chart a reply draws below a table or for a `chart` fence, and the measures the reader chose for it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChartBlockTest {
    @get:Rule
    val compose = createComposeRule()

    private var markdown = SAME_UNIT
    private var transcript = true
    private var growing by mutableStateOf(false)
    private var registry by mutableStateOf<SaveableStateRegistry?>(SaveableStateRegistry(null) { true })

    @Test
    fun measuresOnOneAxis_switchOffIndependently_downToTheLast() {
        show(SAME_UNIT)

        chip("main (ms)").assertIsSelected().performClick()
        chip("main (ms)").assertIsNotSelected()
        chip("branch (ms)").assertIsSelected().performClick()

        chip("branch (ms)").assertIsSelected()
    }

    @Test
    fun measuresWithDifferentUnits_showOneAtATime() {
        show(DIFFERENT_UNITS)
        chip("Time (ms)").assertIsSelected()
        chip("Size (MB)").assertIsNotSelected().performClick()

        chip("Size (MB)").assertIsSelected()
        chip("Time (ms)").assertIsNotSelected()
    }

    @Test
    fun orderedSteps_drawALineOfTheChosenMeasures() {
        show(BUILDS)
        compose.onNodeWithContentDescription("Chart: main (ms), branch (ms)").assertExists()

        chip("main (ms)").performClick()

        compose.onNodeWithContentDescription("Chart: branch (ms)").assertExists()
    }

    @Test
    fun chosenMeasure_isRestoredOnItsOwnTableOnly() {
        show(SAME_UNIT)
        chip("main (ms)").performClick()

        recreate(SAME_UNIT)
        chip("main (ms)").assertIsNotSelected()

        recreate(SAME_UNIT.replace("parse", "render"))
        chip("main (ms)").assertIsSelected()
    }

    @Test
    fun chosenMeasure_isNotRestoredOnATableWithTheSameWordsInOtherPlaces() {
        val rows = listOf("D", "E", "F", "G").mapIndexed { row, label -> "| $label | 1$row | 2$row |" }
        show(
            "| T | A (ms) | B (MB) | C (s) |\n|---|---|---|---|\n" +
                rows.mapIndexed { row, cells -> "$cells 3$row |\n" }.joinToString(""),
        )
        chip("C (s)").performClick()

        val moved = listOf("| C (s) | 15 | 25 |") + rows
        recreate("| T | A (ms) | B (MB) |\n|---|---|---|\n" + moved.joinToString("") { "$it\n" })

        chip("A (ms)").assertIsSelected()
    }

    @Test
    fun chartFence_drawsItsTitleTableAndRequestedLine() {
        show("""```chart line "p95 by build"""" + "\n$THREE_BUILDS```\n")

        compose.onNodeWithText("p95 by build").assertExists()
        compose.onNodeWithText("b101").assertExists()
        compose.onNodeWithContentDescription("Chart: p95 (ms)").assertExists()
    }

    @Test
    fun chartFence_stillStreaming_showsOnlyTheTable_untilTheTurnEnds() {
        growing = true
        show("```chart line\n$THREE_BUILDS")
        compose.onNodeWithText("b101").assertExists()
        compose.onNodeWithContentDescription("Chart: p95 (ms)").assertDoesNotExist()

        compose.runOnIdle { growing = false }

        compose.onNodeWithContentDescription("Chart: p95 (ms)").assertExists()
    }

    @Test
    fun chartFence_beforeItsTableParses_showsNoSource() {
        growing = true
        show("```chart line\n| Build | p95 (ms) |\n")

        compose.onNodeWithText("Build", substring = true).assertDoesNotExist()
    }

    @Test
    fun chartFence_withoutATable_staysACodeBlock() {
        show(
            """
            |```chart
            |{"type": "bar"}
            |```
            |
            """.trimMargin(),
        )

        compose.onNodeWithText("\"type\"", substring = true).assertExists()
    }

    @Test
    fun chartFence_outsideTheTranscript_staysACodeBlock() {
        transcript = false
        show("```chart line\n$THREE_BUILDS```\n")

        compose.onNodeWithText("| b101 | 182 |", substring = true).assertExists()
        compose.onNodeWithContentDescription("Chart: p95 (ms)").assertDoesNotExist()
    }

    private fun chip(name: String) = compose.onNode(hasText(name) and isSelectable())

    private fun show(table: String) {
        markdown = table
        compose.setContent {
            registry?.let {
                CompositionLocalProvider(LocalSaveableStateRegistry provides it) {
                    val blocks = IncrementalMarkdown().apply { update(markdown) }.document.blocks
                    val fences = fencePlacement(blocks, growing = growing, endsReply = true).takeIf { transcript }
                    MaterialTheme { MarkdownBlocks(blocks = blocks, host = HOST.copy(fences = fences)) }
                }
            }
        }
    }

    /**
     * Disposes the content and rebuilds it from what it saved. `StateRestorationTester` also parcels
     * the values, and its class loader depends on their hash order, so it fails on Vico's saved state.
     */
    private fun recreate(table: String) {
        val saved = compose.runOnIdle { checkNotNull(registry).performSave().also { registry = null } }
        compose.runOnIdle {
            markdown = table
            registry = SaveableStateRegistry(saved) { true }
        }
    }

    private companion object {
        val HOST = MarkdownHost(artifacts = null, images = null, audio = null, quote = null, reply = null, chips = null)
        const val SAME_UNIT =
            """| Test | main (ms) | branch (ms) |
|---|---|---|
| parse | 30 | 20 |
| reduce | 40 | 35 |
| layout | 50 | 45 |
| draw | 60 | 55 |
"""
        const val DIFFERENT_UNITS =
            """| Codec | Time (ms) | Size (MB) |
|---|---|---|
| zstd | 38 | 12 |
| gzip | 95 | 14 |
| brotli | 410 | 11 |
| lz4 | 12 | 19 |
"""
        const val THREE_BUILDS =
            """| Build | p95 (ms) |
|---|---|
| b101 | 182 |
| b102 | 175 |
| b103 | 161 |
"""
        const val BUILDS =
            """| Build | main (ms) | branch (ms) |
|---|---|---|
| b101 | 182 | 171 |
| b102 | 175 | 160 |
| b103 | 161 | 149 |
| b104 | 168 | 141 |
"""
    }
}
