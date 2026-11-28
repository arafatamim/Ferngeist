package com.tamimarafat.ferngeist.feature.chat.ui.composer

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private val DpRect.width get() = right - left

@OptIn(ExperimentalTestApi::class, ExperimentalMaterial3ExpressiveApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w480dp-h800dp")
class ComposerSuggestionMotionTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val help = ComposerSuggestion("help", "help")
    private val status = ComposerSuggestion("status", "status")
    private val suggestions = mutableStateOf(ComposerSuggestionState(0, listOf(help, status), expanded = true))

    @Test
    fun clearedMatches_keepChipsVisibleAndDisabledUntilExitEnds() {
        showSuggestions()
        compose.onNodeWithText("help").assertExists()
        compose.mainClock.autoAdvance = false

        compose.runOnIdle { suggestions.value = ComposerSuggestionState(null, emptyList(), expanded = true) }
        repeat(4) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
        }
        compose.onNodeWithText("help").assertIsNotEnabled()

        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithText("help").assertDoesNotExist()
    }

    @Test
    fun relabeledMatch_usesItsNewSizeWhileChipsAreMoving() {
        val path = "feature/chat/build.gradle.kts"
        val fullPath = ComposerSuggestion(path, path)
        val filename = ComposerSuggestion(path, "build.gradle.kts")
        suggestions.value = ComposerSuggestionState(0, listOf(fullPath, help), expanded = true)
        showSuggestions()
        val oldWidth = compose.onNodeWithText(fullPath.label).getUnclippedBoundsInRoot().width
        val chip = compose.onNodeWithText(filename.label)
        compose.mainClock.autoAdvance = false

        compose.runOnIdle { suggestions.value = ComposerSuggestionState(0, listOf(help, filename), expanded = true) }
        val widths =
            List(8) {
                compose.mainClock.advanceTimeByFrame()
                if (compose.onAllNodesWithText(filename.label).fetchSemanticsNodes().isEmpty()) {
                    null
                } else {
                    chip.getUnclippedBoundsInRoot().width
                }
            }.filterNotNull()
        compose.mainClock.advanceTimeBy(1000)
        val settled = chip.getUnclippedBoundsInRoot().width

        assertTrue("The filename should take less space than the full path", settled < oldWidth)
        assertEquals(listOf(settled), widths.distinct())
    }

    @Test
    fun selectingAnOffscreenMatch_scrollsItIntoView() {
        val matches = List(8) { ComposerSuggestion("command-$it", "Long command name $it") }
        suggestions.value = ComposerSuggestionState(0, matches, expanded = true)
        showSuggestions(Modifier.width(180.dp))
        val lastChip = compose.onNodeWithText(matches.last().label)
        lastChip.assertIsNotDisplayed()

        compose.runOnIdle { suggestions.value.selected = matches.lastIndex }

        lastChip.assertIsDisplayed()
    }

    @Test
    fun reorderedMatches_moveThroughIntermediatePositions() {
        showSuggestions()
        val chip = compose.onNodeWithText("help")
        val before = chip.getUnclippedBoundsInRoot().left
        compose.mainClock.autoAdvance = false

        compose.runOnIdle { suggestions.value = ComposerSuggestionState(0, listOf(status, help), expanded = true) }
        val positions =
            List(8) {
                compose.mainClock.advanceTimeByFrame()
                chip.getUnclippedBoundsInRoot().left
            }

        compose.mainClock.advanceTimeBy(1000)
        val settled = chip.getUnclippedBoundsInRoot().left
        assertTrue(
            "The chip should move between $before and $settled, but was at $positions",
            positions.any { it > before && it < settled },
        )
    }

    private fun showSuggestions(modifier: Modifier = Modifier) {
        compose.setContent {
            MaterialExpressiveTheme {
                ComposerSuggestionRow(state = suggestions.value, onSelect = { _, _ -> }, modifier = modifier)
            }
        }
    }
}
