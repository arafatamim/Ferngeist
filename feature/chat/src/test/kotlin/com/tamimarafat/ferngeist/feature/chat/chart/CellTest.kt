package com.tamimarafat.ferngeist.feature.chat.chart

import org.junit.Assert.assertEquals
import org.junit.Test

class CellTest {
    @Test
    fun readCell_singleNumber_readsValueAndUnit() {
        val expected =
            mapOf(
                "57,057" to Cell.Number(57057.0, null),
                "~340 ms" to Cell.Number(340.0, "ms"),
                "1.2k" to Cell.Number(1200.0, null),
                "1.2k tokens" to Cell.Number(1200.0, "tokens"),
                "3M" to Cell.Number(3_000_000.0, null),
                "12MB" to Cell.Number(12.0, "MB"),
                "7B" to Cell.Number(7.0, "B"),
                "-4%" to Cell.Number(-4.0, "%"),
                "−0.5" to Cell.Number(-0.5, null),
                "+3" to Cell.Number(3.0, null),
                "$12.50" to Cell.Number(12.5, "$"),
                "40 req/s" to Cell.Number(40.0, "req/s"),
            )
        assertEquals(expected, expected.mapValues { (text, _) -> readCell(text) })
    }

    @Test
    fun readCell_placeholder_isMissing() {
        listOf("", " ", "-", "–", "—", "n/a", "N/A").forEach { assertEquals(it, Cell.Missing, readCell(it)) }
    }

    @Test
    fun readCell_notExactlyOneNumber_isUnreadable() {
        listOf(
            "12/12",
            "77 of 87",
            "3–10k",
            "3-5",
            "3.4 → 2.1",
            "3m 20s",
            "<5",
            "1,5",
            "0,123",
            "1,2345",
            "2 (one flaky)",
            "1.2.3",
            "2026-12-27",
            "yes",
            "1e5",
            "9".repeat(400),
        ).forEach { assertEquals(it, Cell.Unreadable, readCell(it)) }
    }
}
