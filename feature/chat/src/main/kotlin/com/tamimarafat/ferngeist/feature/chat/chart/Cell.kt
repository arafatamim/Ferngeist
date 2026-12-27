package com.tamimarafat.ferngeist.feature.chat.chart

/** What a table cell holds, read from its rendered text. */
internal sealed interface Cell {
    data class Number(
        val value: Double,
        val unit: String?,
    ) : Cell

    data object Missing : Cell

    /** Text, a range, a ratio, a duration: anything that is not exactly one number. */
    data object Unreadable : Cell
}

/**
 * Reads one number, or refuses. `1,5` is refused because it may be a decimal comma, and `B` stays
 * a unit because agents write it for bytes.
 */
internal fun readCell(text: String): Cell {
    val trimmed = text.trim()
    if (trimmed.lowercase() in missing) return Cell.Missing
    val groups = number.matchEntire(trimmed)?.groupValues ?: return Cell.Unreadable
    val magnitude = groups[DIGITS].replace(",", "").toDouble() * factor(groups[SCALE])
    val unit = (groups[CURRENCY] + groups[UNIT]).ifEmpty { null }
    val value = if (groups[MINUS].isEmpty()) magnitude else -magnitude
    return if (value.isFinite()) Cell.Number(value, unit) else Cell.Unreadable
}

private fun factor(scale: String): Double =
    when (scale) {
        "k", "K" -> THOUSAND
        "M" -> MILLION
        else -> 1.0
    }

private const val THOUSAND = 1e3
private const val MILLION = 1e6

private val missing = setOf("", "-", "–", "—", "n/a")

// The groups of [number], in order.
private const val MINUS = 1
private const val CURRENCY = 2
private const val DIGITS = 3
private const val SCALE = 4
private const val UNIT = 5

private val number =
    Regex(
        """[~≈]?\s*(?:([-−])|\+)?\s*([$€£¥₹])?""" +
            """([1-9]\d{0,2}(?:,\d{3})+(?:\.\d+)?|\d+(?:\.\d+)?|\.\d+)""" +
            """([kKM](?!\p{L}))?(?:\s*(%|/?[\p{L}°]{1,12}(?:/\p{L}{1,12})?))?""",
    )
