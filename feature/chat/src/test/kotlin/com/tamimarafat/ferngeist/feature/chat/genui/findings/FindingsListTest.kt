package com.tamimarafat.ferngeist.feature.chat.genui.findings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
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
import org.junit.Assert.assertTrue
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

    private var markdown = FENCE
    private var registry by mutableStateOf<SaveableStateRegistry?>(SaveableStateRegistry(null) { true })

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
    fun more_opensTheRestOfALongDetail() {
        val detail = "A sentence that goes on about what breaks. ".repeat(8).trim()
        render(listOf("```findings", "- [low] Unused", "  $detail", "```", "").joinToString("\n"))

        fun height() =
            compose
                .onNodeWithText(detail, useUnmergedTree = true)
                .fetchSemanticsNode()
                .size.height
        val collapsed = height()

        compose.onNodeWithText("More").performClick()
        assertTrue(height() > collapsed)

        compose.onNodeWithText("Less").performClick()
        assertEquals(collapsed, height())
    }

    @Test
    fun ticks_areRestoredOnTheirOwnListOnly() {
        render(FENCE)
        compose.onNodeWithText("Second").performClick()

        recreate(FENCE)
        compose.onNodeWithText("1 of 3 selected").assertExists()

        recreate(FENCE.replace("Third", "Other"))
        compose.onNodeWithText("3 findings").assertExists()
    }

    @Test
    fun unreadableFence_staysACodeBlock() {
        render(
            """
            |```findings
            |- [low] Unused
            |And a note.
            |```
            |
            """.trimMargin(),
        )

        compose.onNodeWithText("And a note.", substring = true).assertExists()
    }

    private fun render(
        markdown: String,
        growing: Boolean = false,
    ) {
        this.markdown = markdown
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
            )
        compose.setContent {
            registry?.let {
                CompositionLocalProvider(LocalWorkspaceRoot provides "/work", LocalSaveableStateRegistry provides it) {
                    val blocks = IncrementalMarkdown().apply { update(this@FindingsListTest.markdown) }.document.blocks
                    val fences = fencePlacement(blocks, growing = growing, endsReply = true)
                    MaterialTheme { MarkdownBlocks(blocks = blocks, host = host.copy(fences = fences)) }
                }
            }
        }
    }

    /** Disposes the content and rebuilds it, showing [markdown], from what it saved. */
    private fun recreate(markdown: String) {
        val saved = compose.runOnIdle { checkNotNull(registry).performSave().also { registry = null } }
        compose.runOnIdle {
            this.markdown = markdown
            registry = SaveableStateRegistry(saved) { true }
        }
    }

    private companion object {
        const val FENCE =
            """```findings
- [high] Token is logged (a/Login.kt:88)
  A failed login logs it.
- [medium] Second
- [low] Third
```
"""
    }
}
