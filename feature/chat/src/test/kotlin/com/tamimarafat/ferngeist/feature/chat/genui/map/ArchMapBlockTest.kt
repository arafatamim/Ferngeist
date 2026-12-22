package com.tamimarafat.ferngeist.feature.chat.genui.map

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.openui.lang.OpenUIObject
import com.openui.lang.OpenUIValue
import com.tamimarafat.ferngeist.feature.chat.genui.LocalGenUiFileOpener
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The outline is the map; a tap is the why and the way in. The sheet must carry the node's note and
 * both directions of relations, and Open must hand the app's one file opener exactly the path the
 * fence supplied — or stay absent when there is no valid path or no host to open it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArchMapBlockTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun map_drawsTheTitleAndEachNodesRelations() {
        render()

        compose.onNodeWithText("Checkout change").assertIsDisplayed()
        compose.onNodeWithText("app").assertIsDisplayed()
        compose.onNodeWithText("→ feature/chat (hosts)").assertExists()
        compose.onNodeWithText("→ acp-bridge (calls)").assertExists()
    }

    @Test
    fun tappingANode_showsItsLabelNoteAndRelations() {
        render()

        compose.onNodeWithText("feature/chat").performClick()

        compose.onAllNodesWithText("feature/chat").assertCountEquals(2)
        compose.onNodeWithText("owns the new checkout sheet").assertExists()
        compose.onNodeWithText("Uses").assertExists()
        compose.onNodeWithText("Used by").assertExists()
        // The Uses entry repeats the chip's line; the Used by entry exists only in the sheet.
        compose.onAllNodesWithText("→ acp-bridge (calls)").assertCountEquals(2)
        compose.onNodeWithText("→ app (hosts)").assertExists()
    }

    @Test
    fun openFile_handsTheOpenerThePathAndNoLine() {
        val opened = mutableListOf<Pair<List<String>, Int?>>()
        render(opener = { paths, line -> opened += paths to line })

        compose.onNodeWithText("app").performClick()
        compose.onNodeWithText("Open file").performClick()

        assertEquals(listOf(listOf("app/build.gradle.kts") to null), opened)
    }

    @Test
    fun invalidPath_showsNoOpenActionAndNoPath() {
        render(nodes = mapNodes(chatPath = "../secret"))

        compose.onNodeWithText("feature/chat").performClick()

        compose.onNodeWithText("owns the new checkout sheet").assertExists()
        compose.onAllNodesWithText("Open file").assertCountEquals(0)
        compose.onAllNodesWithText("../secret").assertCountEquals(0)
    }

    @Test
    fun withoutAnOpener_theNoteAndPathStillDrawButOpenDoesNot() {
        render()

        compose.onNodeWithText("app").performClick()

        compose.onNodeWithText("hosts the new checkout entry").assertExists()
        compose.onNodeWithText("app/build.gradle.kts").assertExists()
        compose.onAllNodesWithText("Open file").assertCountEquals(0)
    }

    private fun render(
        opener: ((List<String>, Int?) -> Unit)? = null,
        nodes: List<OpenUIValue> = mapNodes(),
        edges: List<OpenUIValue> = mapEdges(),
    ) {
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalGenUiFileOpener provides opener) {
                    ArchMapBlock(
                        title = "Checkout change",
                        nodes = nodes,
                        edges = edges,
                    )
                }
            }
        }
    }

    private fun mapNodes(chatPath: String? = null): List<OpenUIValue> =
        listOf(
            node("app", "app", "hosts the new checkout entry", "app/build.gradle.kts"),
            node("chat", "feature/chat", "owns the new checkout sheet", chatPath),
            node("bridge", "acp-bridge", "carries the new event"),
        )

    private fun mapEdges(): List<OpenUIValue> = listOf(edge("app", "chat", "hosts"), edge("chat", "bridge", "calls"))

    private fun node(
        id: String,
        label: String,
        note: String,
        path: String? = null,
    ): OpenUIValue =
        OpenUIObject(
            listOfNotNull(
                "id" to OpenUIValue.of(id),
                "label" to OpenUIValue.of(label),
                "note" to OpenUIValue.of(note),
                path?.let { "path" to OpenUIValue.of(it) },
            ),
        )

    private fun edge(
        from: String,
        to: String,
        label: String? = null,
    ): OpenUIValue =
        OpenUIObject(
            listOfNotNull(
                "from" to OpenUIValue.of(from),
                "to" to OpenUIValue.of(to),
                label?.let { "label" to OpenUIValue.of(it) },
            ),
        )
}
