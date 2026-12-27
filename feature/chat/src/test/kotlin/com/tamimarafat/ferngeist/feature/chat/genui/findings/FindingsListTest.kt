package com.tamimarafat.ferngeist.feature.chat.genui.findings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.tamimarafat.ferngeist.feature.chat.IncrementalMarkdown
import com.tamimarafat.ferngeist.feature.chat.artifact.ui.ArtifactAccess
import com.tamimarafat.ferngeist.feature.chat.genui.fencePlacement
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownBlocks
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownHost
import com.tamimarafat.ferngeist.feature.chat.ui.LocalWorkspaceRoot
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Ticking findings and asking for the fix, through the fence as the transcript draws it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FindingsListTest {
    private val drafts = mutableListOf<String>()
    private val opened = mutableListOf<Pair<List<String>, Int?>>()

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun fix_draftsOnlyTheTickedFindingsInListOrder() {
        render(FENCE)
        compose.onNodeWithText("Select what to fix").assertIsNotEnabled()

        compose.onNodeWithText("Third").performClick()
        compose.onNodeWithText("Token is logged", substring = true).performClick()
        compose.onNodeWithText("Fix these 2").performClick()

        assertEquals(listOf("Fix these findings:\n- Token is logged (a/Login.kt:88)\n- Third"), drafts)
    }

    @Test
    fun selectAll_thenClear_leavesNothingToFix() {
        render(FENCE)

        compose.onNodeWithText("Select all").performClick()
        compose.onNodeWithText("Fix these 3").assertExists()
        compose.onNodeWithText("Clear").performClick()

        compose.onNodeWithText("Select what to fix").assertIsNotEnabled()
    }

    @Test
    fun fileLink_opensTheFileAtItsLineWithoutTicking() {
        render(FENCE)

        compose.onNodeWithText("Login.kt:88").performClick()

        assertEquals(listOf(listOf("a/Login.kt") to 88), opened)
        compose.onNodeWithText("3 findings").assertExists()
    }

    @Test
    fun whileTheFenceIsWritten_finishedItemsShowButCannotBeTicked() {
        render(FENCE.substringBefore("\n```\n"), growing = true)

        compose.onNodeWithText("Second").performClick()

        compose.onNodeWithText("2 findings").assertExists()
        compose.onAllNodesWithText("Third").fetchSemanticsNodes().let { assertEquals(0, it.size) }
    }

    @Test
    fun unreadableFence_staysACodeBlock() {
        render("```findings\n- [low] Unused\nAnd a note.\n```\n")

        compose.onNodeWithText("And a note.", substring = true).assertExists()
    }

    private fun render(
        markdown: String,
        growing: Boolean = false,
    ) {
        val blocks = IncrementalMarkdown().apply { update(markdown) }.document.blocks
        val access =
            ArtifactAccess(
                open = {},
                download = { _, _ -> },
                stat = { emptyList() },
                thumbnail = { _, _ -> error("no thumbnails here") },
                openFile = { files, line -> opened += files to line },
            )
        val host =
            MarkdownHost(
                artifacts = access,
                images = null,
                audio = null,
                quote = null,
                reply = { drafts += it },
                chips = null,
                fences = fencePlacement(blocks, growing = growing, endsReply = true),
            )
        compose.setContent {
            CompositionLocalProvider(LocalWorkspaceRoot provides "/work") {
                MaterialTheme { MarkdownBlocks(blocks = blocks, host = host) }
            }
        }
    }

    private companion object {
        const val FENCE =
            "```findings\n" +
                "- [high] Token is logged (a/Login.kt:88)\n  A failed login logs it.\n" +
                "- [medium] Second\n" +
                "- [low] Third\n```\n"
    }
}
