package com.tamimarafat.ferngeist.feature.chat.ui

import androidx.compose.ui.text.TextRange
import com.tamimarafat.ferngeist.core.model.ChatCommand
import com.tamimarafat.ferngeist.feature.chat.ui.composer.ComposerSuggestion
import com.tamimarafat.ferngeist.feature.chat.ui.composer.ComposerSuggestionState
import com.tamimarafat.ferngeist.feature.chat.ui.composer.commandSuggestions
import com.tamimarafat.ferngeist.feature.chat.ui.composer.fileMentionSuggestions
import com.tamimarafat.ferngeist.feature.chat.ui.composer.matchingSuggestions
import com.tamimarafat.ferngeist.feature.chat.ui.composer.moveSuggestionSelection
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkspaceMentionTest {
    @Test
    fun slashSuggestions_useSheetRecencyAmongEquallyRelevantCommands() {
        val commands =
            listOf("compare", "compact", "compose", "clear", "diff", "help", "model", "plan", "reset", "status")
                .map { ChatCommand(it) }
        val recents = listOf("removed", "compose", "compare")

        assertEquals(
            listOf("compose", "compare", "compact"),
            commandSuggestions(commands, "comp", recents).map { it.value },
        )
        assertEquals("compact", commandSuggestions(commands, "compact", recents).first().value)
    }

    @Test
    fun slashPrefix_previewsRemainderOfFirstCommand() {
        val suggestions =
            listOf(ComposerSuggestion("review", "review [base branch]"), ComposerSuggestion("reset", "reset"))
        val state = ComposerSuggestionState(start = 0, suggestions = suggestions, expanded = true)

        assertEquals("view", state.inlineHint("/re", TextRange(3)))
    }

    @Test
    fun filePathPrefix_previewsRemainderOfPath() {
        val suggestions = listOf(ComposerSuggestion("app/README.md", "README.md"))
        val state = ComposerSuggestionState(start = 5, suggestions = suggestions, expanded = true)

        assertEquals("README.md", state.inlineHint("open @app/", TextRange(10)))
    }

    @Test
    fun fuzzyFileMatch_previewsLabelInBrackets() {
        val suggestions = listOf(ComposerSuggestion("app/README.md", "README.md"))
        val state = ComposerSuggestionState(start = 0, suggestions = suggestions, expanded = true)

        assertEquals(" [README.md]", state.inlineHint("@rdm", TextRange(4)))
    }

    @Test
    fun draftContinuesAfterCursor_suppressesHint() {
        val suggestions = listOf(ComposerSuggestion("app/README.md", "README.md"))
        val state = ComposerSuggestionState(start = 0, suggestions = suggestions, expanded = true)

        assertEquals(null, state.inlineHint("@rea please", TextRange(4)))
    }

    @Test
    fun fileMentionSuggestions_showRelativePathsForSameNameMatches() {
        val paths =
            listOf(
                "app/build.gradle.kts",
                "build.gradle.kts",
                "feature/chat/build.gradle.kts",
                "docs/README.md",
            )

        assertEquals(
            listOf("app/build.gradle.kts", "build.gradle.kts", "feature/chat/build.gradle.kts", "README.md"),
            fileMentionSuggestions(paths).map { it.label },
        )
    }

    @Test
    fun exactAndPrefixMatchesRankAboveSubstringAndFuzzyMatches() {
        val commands = listOf("codebase-memory-mcp:review_change_impact", "auto-compact", "compact-all", "compact")

        assertEquals(
            listOf("compact", "compact-all", "auto-compact", "codebase-memory-mcp:review_change_impact"),
            matchingSuggestions(commands, "compact"),
        )
    }

    @Test
    fun fuzzyFileSearchRanksTighterMatchesFirstIgnoringCase() {
        assertEquals(
            listOf("src/ChatComposerHost.kt", "src/ComponentCommandHistory.kt"),
            matchingSuggestions(
                listOf("src/ComponentCommandHistory.kt", "src/Other.kt", "src/ChatComposerHost.kt"),
                "cch",
            ),
        )
    }

    @Test
    fun queryOnlyStartsAtWordBoundaryAndUsesCursor() {
        assertEquals("cm", workspaceMentionQuery("hello @cm world", 9)?.second)
        assertEquals(null, workspaceMentionQuery("a@cm", 4))
    }

    @Test
    fun keyboardSelectionStaysWithinResults() {
        assertEquals(1, moveSuggestionSelection(0, 1, 3))
        assertEquals(2, moveSuggestionSelection(2, 1, 3))
        assertEquals(0, moveSuggestionSelection(0, -1, 3))
    }

    @Test
    fun slashCommandQueryOnlyMatchesTheCommandAtTheStart() {
        assertEquals("rev", slashCommandQuery("/rev", 4))
        assertEquals("", slashCommandQuery("/", 1))
        assertEquals(null, slashCommandQuery("open /src", 9))
        assertEquals(null, slashCommandQuery("/review main", 12))
        assertEquals(null, slashCommandQuery("/review main", 3))
    }
}
