package com.tamimarafat.ferngeist.feature.chat.chart

import java.math.BigInteger
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** Whether a line may join these labels, which an axis always draws at even distances. */
internal enum class LabelSpacing {
    /** Ascending, evenly spaced steps. */
    EVEN,

    /** Numbers or dates a line would misplace. */
    UNEVEN,

    /** Names, or steps whose distance is not known. */
    UNORDERED,
}

internal fun labelSpacing(labels: List<String>): LabelSpacing =
    quantities(labels)?.let(::spacingOf)
        ?: calendarSpacing(labels)
        ?: if (areReleases(labels)) LabelSpacing.EVEN else LabelSpacing.UNORDERED

private fun spacingOf(positions: List<Double>): LabelSpacing {
    val steps = positions.zipWithNext { a, b -> b - a }
    val first = steps.firstOrNull() ?: return LabelSpacing.UNORDERED
    return when {
        first == 0.0 || steps.any { abs(it - first) > abs(first) * STEP_TOLERANCE } -> LabelSpacing.UNEVEN
        first > 0 -> LabelSpacing.EVEN
        else -> LabelSpacing.UNORDERED
    }
}

/** Where each label sits when all of them are dates, plain numbers or numbered steps; null when they are not. */
private fun quantities(labels: List<String>): List<Double>? = dates(labels) ?: numbers(labels) ?: numberedSteps(labels)

private fun dates(labels: List<String>): List<Double>? {
    val days = labels.map { it.toDate() ?: return null }
    // Months differ in length, so a monthly series on one day of the month counts in months.
    val unit = if (days.distinctBy { it.dayOfMonth }.size == 1) ChronoUnit.MONTHS else ChronoUnit.DAYS
    val weekly = days.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b) }.distinct().size == 1
    val counted = if (weekly) ChronoUnit.DAYS else unit
    return days.map { counted.between(days.first(), it).toDouble() }
}

private fun String.toDate(): LocalDate? =
    try {
        if (yearMonth.matches(this)) YearMonth.parse(this).atDay(1) else LocalDate.parse(this)
    } catch (_: DateTimeParseException) {
        null
    }

private fun numbers(labels: List<String>): List<Double>? {
    val cells = labels.map { readCell(it) as? Cell.Number ?: return null }
    val oneUnit = cells.distinctBy { it.unit }.size == 1
    return if (oneUnit) cells.map { it.value } else null
}

/**
 * `b101`, `Week 3`: one sequence word and a rising number. The words are listed because a number
 * after any other name (`Group 1`, `Rule 2`) tells members apart and says nothing about order.
 */
private fun numberedSteps(labels: List<String>): List<Double>? {
    val parts = labels.map { numbered.matchEntire(it)?.destructured ?: return null }
    val words = parts.map { (word, _) -> word.lowercase() }.distinct()
    return parts
        .map { (_, number) -> number.toDouble() }
        .takeIf { words.size == 1 && words.single() in sequenceWords }
}

/** The spacing of month or weekday names, or null for any others. */
private fun calendarSpacing(labels: List<String>): LabelSpacing? =
    spacingIn(labels, Month.entries.map { it.name }) ?: spacingIn(labels, DayOfWeek.entries.map { it.name })

private fun spacingIn(
    labels: List<String>,
    names: List<String>,
): LabelSpacing? {
    val positions =
        labels.map { label ->
            names.indexOfFirst { it.equals(label, ignoreCase = true) || it.take(SHORT_NAME).equals(label, true) }
        }
    // A year or week may wrap around.
    val steps = positions.zipWithNext { a, b -> (b - a).mod(names.size) }.distinct()
    return when {
        -1 in positions -> null
        steps.size > 1 -> LabelSpacing.UNEVEN
        steps.singleOrNull() == 1 -> LabelSpacing.EVEN
        else -> LabelSpacing.UNORDERED
    }
}

/** Dotted versions in ascending order. Releases are steps however far apart their numbers are. */
private fun areReleases(labels: List<String>): Boolean {
    val versions = labels.map { release.matchEntire(it)?.groupValues?.get(1) ?: return false }
    return versions.zipWithNext().all { (a, b) -> compareVersions(a, b) < 0 }
}

private fun compareVersions(
    a: String,
    b: String,
): Int {
    val left = a.split('.').map(String::toBigInteger)
    val right = b.split('.').map(String::toBigInteger)
    return left.zip(right, BigInteger::compareTo).firstOrNull { it != 0 } ?: left.size.compareTo(right.size)
}

private const val STEP_TOLERANCE = 1e-6
private const val SHORT_NAME = 3

private val yearMonth = Regex("""\d{4}-\d{2}""")
private val numbered = Regex("""(\p{L}+)[\s#-]*(\d+)""")

// `v1.2` is a release; a bare `1.2` is a number unless it has a third part.
private val release = Regex("""(?:v(?=\d+\.)|(?=\d+\.\d+\.))(\d+(?:\.\d+)+)""")
private val sequenceWords =
    "b build d day epoch iteration month q quarter release round sprint step v version w week year"
        .split(' ')
        .toSet()
