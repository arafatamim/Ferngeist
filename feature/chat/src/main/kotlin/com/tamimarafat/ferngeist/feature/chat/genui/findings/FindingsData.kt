package com.tamimarafat.ferngeist.feature.chat.genui.findings

import com.adamglin.compose.markdown.core.model.BlockNode

internal enum class Severity { HIGH, MEDIUM, LOW }

/** Where a finding is: [text] as the agent wrote it, and the [path] and [line] it names. */
internal data class FindingLocation(
    val text: String,
    val path: String,
    val line: Int?,
)

internal data class Finding(
    val severity: Severity,
    val title: String,
    val location: FindingLocation?,
    val detail: String,
)

internal val BlockNode.FencedCodeBlock.isFindingsFence: Boolean
    get() = (languageHint ?: infoString).orEmpty().trim().equals("findings", ignoreCase = true)

private val itemLine = Regex("""^(?:[-*+]|\d+[.)])\s+\[(high|medium|low)]\s+(\S.*)$""", RegexOption.IGNORE_CASE)

// The last " (" opens the location, so brackets inside a path, like `app/(auth)/page.tsx`, stay in it.
private val trailingBrackets = Regex("""^(.*\S)\s+\((\S+)\)$""")
private val location = Regex("""^(.+?)(?::(\d+)[\d,:–-]*)?$""")

/**
 * The findings in the body of a `findings` fence, or null when any line is not part of one: a list
 * that dropped what it could not read would hide a problem. While the fence is still [open], its
 * last item may be half-written, so it is left out.
 */
internal fun readFindings(
    source: String,
    open: Boolean = false,
): List<Finding>? {
    val items = mutableListOf<MutableList<String>>()
    source.lines().filter { it.isNotBlank() }.forEach { line ->
        when {
            itemLine.matches(line.trimEnd()) -> items += mutableListOf(line.trimEnd())
            items.isEmpty() || !line.first().isWhitespace() -> return null
            else -> items.last() += line.trim()
        }
    }
    val complete = if (open) items.dropLast(1) else items
    return complete.map { it.toFinding() }.takeIf { it.isNotEmpty() }
}

private fun List<String>.toFinding(): Finding {
    val (severity, heading) = checkNotNull(itemLine.find(first())).destructured
    val brackets = trailingBrackets.find(heading)
    val location = brackets?.groupValues?.get(2)?.let(::readLocation)
    return Finding(
        severity = Severity.valueOf(severity.uppercase()),
        title = if (location == null) heading else brackets.groupValues[1],
        location = location,
        detail = drop(1).joinToString(" "),
    )
}

/** Null when [brackets] hold a remark and not a file: a file has a line, a folder or an extension. */
private fun readLocation(brackets: String): FindingLocation? {
    val text = brackets.trim('`')
    val match = location.find(text) ?: return null
    val path = match.groupValues[1]
    val line = match.groupValues[2].toIntOrNull()
    return FindingLocation(text, path, line).takeIf { line != null || '/' in path || '.' in path }
}

/** The message that asks for [findings] to be fixed, after [intro]. */
internal fun fixRequest(
    intro: String,
    findings: List<Finding>,
): String =
    findings.joinToString("\n", prefix = "$intro\n") { finding ->
        "- ${finding.title}" + finding.location?.let { " (${it.text})" }.orEmpty()
    }
