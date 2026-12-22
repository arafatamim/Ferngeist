package com.tamimarafat.ferngeist.feature.chat.genui.chart

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.openui.lang.OpenUIArray
import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue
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
                    Chart(CHART_A)
                    Chart(CHART_B)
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
        val restore = Recreation(compose)
        restore.setContent {
            MaterialTheme {
                Column {
                    Chart(CHART_A)
                    Chart(CHART_B)
                }
            }
        }
        compose.onNodeWithContentDescription("Hide p50 series").performClick()

        restore.recreate()

        compose.onAllNodesWithContentDescription("Show p50 series").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Hide a series").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Hide b series").assertCountEquals(1)
    }

    @Test
    fun legendMask_survivesTheFenceGrowing() {
        var chart by mutableStateOf(CHART_A)
        compose.setContent {
            MaterialTheme {
                Column {
                    Chart(chart)
                }
            }
        }
        compose.onNodeWithContentDescription("Hide p50 series").performClick()

        compose.runOnIdle { chart = CHART_A_GROWN }

        compose.onAllNodesWithContentDescription("Show p50 series").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Hide p95 series").assertCountEquals(1)
    }

    @Test
    fun restoredMask_droppedWhenAnotherChartOccupiesTheSlot() {
        val restore = Recreation(compose)
        var chart = CHART_A
        restore.setContent {
            MaterialTheme {
                Column {
                    Chart(chart)
                }
            }
        }
        compose.onNodeWithContentDescription("Hide p50 series").performClick()

        // Plain var: the composition only re-runs when the tester recreates it, so the saved mask
        // is still the one chosen for chart A.
        chart = CHART_C
        restore.recreate()

        compose.onAllNodesWithContentDescription("Hide q50 series").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Hide q95 series").assertCountEquals(1)
        compose.onAllNodesWithContentDescription("Hide q99 series").assertCountEquals(1)
    }

    private companion object {
        val CHART_A =
            chart(
                ChartKind.LINE,
                "Latency",
                series("p50", 1),
                series("p95", 2),
            )
        val CHART_A_GROWN =
            chart(
                ChartKind.LINE,
                "Latency",
                series("p50", 1),
                series("p95", 2, 3),
            )
        val CHART_B =
            chart(
                ChartKind.BAR,
                "Throughput",
                series("a", 1),
                series("b", 2),
            )
        val CHART_C =
            chart(
                ChartKind.LINE,
                "Latency",
                series("q50", 1),
                series("q95", 2),
                series("q99", 3),
            )

        fun chart(
            kind: ChartKind,
            title: String,
            vararg series: ChartSeries,
        ): ChartData = ChartData(kind, title, series.toList(), unit = null)

        fun series(
            name: String,
            vararg values: Int,
        ): ChartSeries =
            ChartSeries(name, values.mapIndexed { index, value -> ChartPoint("M$index", value.toDouble()) })
    }
}

/** One fence's `Chart`, drawn from the props the runtime hands the component. */
@Composable
private fun Chart(chart: ChartData) {
    ChartBlock(
        kind = chart.kind,
        title = chart.title,
        series =
            chart.series.map { line ->
                OpenUIObject(
                    listOf(
                        "name" to OpenUIValue.of(line.name),
                        "points" to
                            OpenUIArray(
                                line.points.map { point ->
                                    OpenUIObject(
                                        listOf(
                                            "label" to OpenUIValue.of(point.label),
                                            "value" to OpenUIValue.of(point.value),
                                        ),
                                    )
                                },
                            ),
                    ),
                )
            },
        unit = chart.unit,
    )
}

/**
 * Disposes the content and rebuilds it from what it saved. `StateRestorationTester` also parcels the
 * values, and its class loader depends on their hash order: with Vico's saved state in the map, an
 * unrelated edit to the chart made it fail under Robolectric.
 */
private class Recreation(
    private val compose: ComposeContentTestRule,
) {
    private var registry by mutableStateOf<SaveableStateRegistry?>(SaveableStateRegistry(null) { true })

    fun setContent(content: @Composable () -> Unit) =
        compose.setContent {
            registry?.let { CompositionLocalProvider(LocalSaveableStateRegistry provides it, content = content) }
        }

    fun recreate() {
        val saved = compose.runOnIdle { checkNotNull(registry).performSave().also { registry = null } }
        compose.runOnIdle { registry = SaveableStateRegistry(saved) { true } }
    }
}
