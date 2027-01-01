package com.tamimarafat.ferngeist.feature.chat.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.tamimarafat.ferngeist.core.model.artifact.ChatArtifactStat
import com.tamimarafat.ferngeist.feature.chat.artifact.ui.ArtifactAccess
import com.tamimarafat.ferngeist.feature.chat.markdown.InlineChips
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Which file mentions become source chips: source and HTML the host has; media and other files are cards only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FileChipsTest {
    @get:Rule
    val compose = createComposeRule()

    private val host =
        ArtifactAccess(
            open = {},
            download = { _, _ -> },
            stat = { paths -> paths.map { ChatArtifactStat(1, "not_found".takeIf { _ -> "gone" in it }) } },
            thumbnail = { _, _ -> error("no thumbnails") },
            openFile = { _, _ -> },
        )

    @Test
    fun `source and html files the host has chip, missing files, media and documents do not`() {
        var chips: InlineChips? = null
        compose.setContent {
            LaunchedEffect(Unit) { host.answerWanted() }
            CompositionLocalProvider(LocalWorkspaceRoot provides "/home/u/app") {
                chips = rememberFileChips(emptySet(), isStreaming = false, artifacts = host)
            }
        }
        val links = listOf("src/A.kt", "report/index.html", "src/gone.kt", "out/clip.mp4", "docs/a.pdf")
        val chipped = { links.map { requireNotNull(chips).link(it) != null } }
        val written = { requireNotNull(chips).find("see lib/gone.kt and lib/B.kt").map { it.first } }
        // The first look only asks the host; the chips are there once it answers.
        compose.runOnIdle {
            assertEquals(List(links.size) { false }, chipped())
            assertEquals(emptyList<IntRange>(), written())
        }

        compose.runOnIdle {
            assertEquals(listOf(true, true, false, false, false), chipped())
            assertEquals(listOf(20..27), written())
        }
    }
}
