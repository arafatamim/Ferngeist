package com.tamimarafat.ferngeist.feature.chat.genui.chart

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.tamimarafat.ferngeist.feature.chat.genui.ChatGenUiLibrary
import com.tamimarafat.ferngeist.genui.GenUiInterpreter
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The legend mask is per chart, not per slot: it must outlive a growing fence and a recreation, and
 * never hide the series of a chart it was not chosen for.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChartLegendStateTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun twoChartsInOneMessage_toggleOneLeavesTheOtherWhole() {
        compose.setContent {
            MaterialTheme {
                Column {
                    Chart(SOURCE_A)
                    Chart(SOURCE_B)
                }
            }
        }

        compose.onNodeWithContentDescription("Hide p50 series").performClick()

        compose.onAllNodesWithContentDescription("Show p50 series").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Hide a series").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Hide b series").assertCountEquals(1)
    }

    @Test
    fun legendMask_survivesRecreation_andTheOtherChartIsUntouched() {
        val restore = StateRestorationTester(compose)
        restore.setContent {
            MaterialTheme {
                Column {
                    Chart(SOURCE_A)
                    Chart(SOURCE_B)
                }
            }
        }
        compose.onNodeWithContentDescription("Hide p50 series").performClick()

        restore.emulateSavedInstanceStateRestore()

        compose.onAllNodesWithContentDescription("Show p50 series").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Hide a series").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Hide b series").assertCountEquals(1)
    }

    @Test
    fun legendMask_survivesTheFenceGrowing() {
        var source by mutableStateOf(SOURCE_A)
        compose.setContent {
            MaterialTheme {
                Column {
                    Chart(source)
                }
            }
        }
        compose.onNodeWithContentDescription("Hide p50 series").performClick()

        compose.runOnIdle { source = SOURCE_A_GROWN }

        compose.onAllNodesWithContentDescription("Show p50 series").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Hide p95 series").assertCountEquals(1)
    }

    @Test
    fun restoredMask_droppedWhenAnotherChartOccupiesTheSlot() {
        val restore = StateRestorationTester(compose)
        var source = SOURCE_A
        restore.setContent {
            MaterialTheme {
                Column {
                    Chart(source)
                }
            }
        }
        compose.onNodeWithContentDescription("Hide p50 series").performClick()

        // Plain var: the composition only re-runs when the tester recreates it, so the saved mask
        // is still the one chosen for chart A.
        source = SOURCE_C
        restore.emulateSavedInstanceStateRestore()

        compose.onAllNodesWithContentDescription("Hide q50 series").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Hide q95 series").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Hide q99 series").assertCountEquals(1)
    }

    private companion object {
        const val SOURCE_A =
            """root = Chart("line", "Latency", [{name: "p50", points: [{label: "Mon", value: 1}]}, """ +
                """{name: "p95", points: [{label: "Mon", value: 2}]}])"""

        const val SOURCE_A_GROWN =
            """root = Chart("line", "Latency", [{name: "p50", points: [{label: "Mon", value: 1}]}, """ +
                """{name: "p95", points: [{label: "Mon", value: 2}, {label: "Tue", value: 3}]}])"""

        const val SOURCE_B =
            """root = Chart("bar", "Throughput", [{name: "a", points: [{label: "Mon", value: 1}]}, """ +
                """{name: "b", points: [{label: "Mon", value: 2}]}])"""

        const val SOURCE_C =
            """root = Chart("line", "Latency", [{name: "q50", points: [{label: "Mon", value: 1}]}, """ +
                """{name: "q95", points: [{label: "Mon", value: 2}]}, """ +
                """{name: "q99", points: [{label: "Mon", value: 3}]}])"""
    }
}

/** One fence's `Chart`, through the same interpreter the chat uses. */
@Composable
private fun Chart(source: String) {
    ChartBlock(
        source = source,
        component = checkNotNull(GenUiInterpreter(ChatGenUiLibrary.library).update(source, finished = true).root),
    )
}
