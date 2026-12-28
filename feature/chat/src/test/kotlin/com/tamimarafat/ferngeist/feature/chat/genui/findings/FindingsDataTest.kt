package com.tamimarafat.ferngeist.feature.chat.genui.findings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The body of a `findings` fence: a permanent format once released, written by agents. */
class FindingsDataTest {
    @Test
    fun items_giveSeverityTitleLocationAndDetail() {
        val expected =
            listOf(
                Finding(
                    Severity.HIGH,
                    "Token is logged",
                    FindingLocation("a/Login.kt:88", "a/Login.kt", 88),
                    "One. Two.",
                ),
                Finding(Severity.LOW, "Unused (old) parameter", null, ""),
            )

        assertEquals(
            expected,
            readFindings(
                """
                |- [high] Token is logged (a/Login.kt:88)
                |  One.
                |  Two.
                |
                |- [low] Unused (old) parameter
                |
                """.trimMargin(),
            ),
        )
        assertEquals(
            expected,
            readFindings(
                listOf("1. [High] Token is logged (`a/Login.kt:88`)", "\tOne. Two.", "* [LOW] Unused (old) parameter")
                    .joinToString("\r\n"),
            ),
        )
    }

    @Test
    fun location_isTheFileInTheLastBrackets() {
        assertEquals(
            FindingLocation("app/(auth)/page.tsx:3", "app/(auth)/page.tsx", 3),
            locationOf("f() fails (app/(auth)/page.tsx:3)"),
        )
        assertEquals(FindingLocation("A.kt:12-20", "A.kt", 12), locationOf("Race (A.kt:12-20)"))
        assertEquals(FindingLocation("Dockerfile:4", "Dockerfile", 4), locationOf("Runs as root (Dockerfile:4)"))
        assertEquals(FindingLocation("core/git", "core/git", null), locationOf("No tests (core/git)"))
    }

    @Test
    fun bracketsWithoutAFile_stayInTheTitle() {
        listOf("Leaks (sometimes)", "Leaks (a.kt:1, b.kt:2)", "Calls close()").forEach { title ->
            assertEquals(listOf(Finding(Severity.LOW, title, null, "")), readFindings("- [low] $title"))
        }
    }

    @Test
    fun anyLineThatIsNotAFinding_failsTheWholeList() {
        listOf(
            "",
            "Two problems:\n- [low] Unused",
            "- [low] Unused\n- No severity",
            "- [low] Unused\nAnd a note.",
            "- [urgent] Unused",
        ).forEach { assertNull(it, readFindings(it)) }
    }

    @Test
    fun openFence_leavesOutTheItemStillBeingWritten() {
        assertEquals(
            listOf("First"),
            readFindings("- [low] First\n  Why.\n- [high] Sec", open = true)?.map { it.title },
        )
        assertNull(readFindings("- [low] First\n  Wh", open = true))
    }

    private fun locationOf(title: String) = readFindings("- [low] $title")?.single()?.location
}
