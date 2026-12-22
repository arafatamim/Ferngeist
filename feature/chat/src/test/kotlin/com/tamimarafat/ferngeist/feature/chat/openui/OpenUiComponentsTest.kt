package com.tamimarafat.ferngeist.feature.chat.openui

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.tamimarafat.ferngeist.feature.chat.IncrementalMarkdown
import com.tamimarafat.ferngeist.feature.chat.MarkdownStateStore
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownHost
import com.tamimarafat.ferngeist.feature.chat.ui.RenderedMarkdown
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OpenUiComponentsTest {
    @get:Rule
    val compose = createComposeRule()

    private fun host(
        openFile: ((String, Int?) -> Unit)? = null,
        onSuggestedReply: ((String) -> Unit)? = null,
        renderOpenUi: Boolean = true,
    ): MarkdownHost =
        MarkdownHost(
            artifacts = null,
            images = null,
            audio = null,
            quote = null,
            chips = null,
            openFile = openFile,
            onSuggestedReply = onSuggestedReply,
            renderOpenUi = renderOpenUi,
        )

    @Test
    fun `suggested reply chip invokes the fill callback and never a send action`() {
        var filled: String? = null
        compose.setContent {
            MaterialTheme {
                OpenUiSuggestedReplies(
                    component = OpenUiComponent.SuggestedReplies(listOf("Compare by p95")),
                    host = host(onSuggestedReply = { filled = it }),
                )
            }
        }

        compose.onNodeWithText("Compare by p95").performClick()
        compose.waitForIdle()

        assertEquals("Compare by p95", filled)
    }

    @Test
    fun `chart exposes point inspection series toggling and the full value list`() {
        val chart =
            OpenUiComponent.Chart(
                title = "Benchmark runs",
                kind = OpenUiChartKind.BAR,
                unit = "ms",
                series =
                    listOf(
                        OpenUiSeries(
                            name = "Run A",
                            points = listOf(OpenUiPoint("p50", 10.0), OpenUiPoint("p95", 20.0)),
                        ),
                    ),
            )
        compose.setContent {
            MaterialTheme { OpenUiChartCard(chart) }
        }

        compose.onNodeWithText("20 ms").assertDoesNotExist()
        compose.onNodeWithContentDescription("Run A · p95: 20 ms").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Run A · p95: 20 ms").assertExists()

        compose.onNodeWithText("All values").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("20 ms").assertExists()

        compose.onNodeWithText("Close").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Run A").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("No series selected").assertExists()
    }

    @Test
    fun `architecture module expands to its reason and opens its file`() {
        var opened: Pair<String, Int?>? = null
        val architecture =
            OpenUiComponent.Architecture(
                title = "Touched modules",
                modules =
                    listOf(
                        OpenUiModule(
                            id = "ui",
                            name = "Chat UI",
                            file = "feature/chat/src/main/kotlin/MessageBubble.kt",
                            why = "Renders the inline component",
                            line = 42,
                        ),
                    ),
                relations = emptyList(),
            )
        compose.setContent {
            MaterialTheme {
                OpenUiArchitectureCard(
                    architecture = architecture,
                    host = host(openFile = { path, line -> opened = path to line }),
                )
            }
        }

        compose.onNodeWithText("Renders the inline component").assertDoesNotExist()
        compose.onNodeWithText("Chat UI").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Renders the inline component").assertExists()

        compose.onNodeWithText("Open file").performClick()
        compose.waitForIdle()

        assertEquals("feature/chat/src/main/kotlin/MessageBubble.kt" to 42, opened)
    }

    @Test
    fun `a fenced openui block in markdown renders as a suggested reply chip`() {
        val markdown =
            """
            Here are the options.

            ```openui
            {"type":"suggested_replies","replies":["Next step"]}
            ```
            """.trimIndent()
        val document = IncrementalMarkdown(MarkdownStateStore.dIALECT).apply { update(markdown) }.document
        var filled: String? = null
        compose.setContent {
            MaterialTheme {
                RenderedMarkdown(
                    text = markdown,
                    document = document,
                    host = host(onSuggestedReply = { filled = it }),
                )
            }
        }

        compose.onNodeWithText("Next step").performClick()
        compose.waitForIdle()

        assertEquals("Next step", filled)
    }

    @Test
    fun `file previews keep an openui fence as code rather than drawing a component`() {
        val markdown =
            """
            ```openui
            {"type":"suggested_replies","replies":["Preview only"]}
            ```
            """.trimIndent()
        val document = IncrementalMarkdown(MarkdownStateStore.dIALECT).apply { update(markdown) }.document
        compose.setContent {
            MaterialTheme {
                RenderedMarkdown(
                    text = markdown,
                    document = document,
                    host = host(onSuggestedReply = {}, renderOpenUi = false),
                )
            }
        }

        compose.onNodeWithText("Preview only").assertDoesNotExist()
    }
}
