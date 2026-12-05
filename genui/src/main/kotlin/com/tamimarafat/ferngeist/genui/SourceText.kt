package com.tamimarafat.ferngeist.genui

/**
 * Turns raw model output into statements (`spec/language.md` §1.2 and §1.4).
 *
 * The whole buffer is prepared and split on every chunk. That is what makes reconciliation (§4.4)
 * and a boundary that turns out to be a continuation (§4.1) correct without an incremental cache:
 * a late fence opener, or a `?` on the next line, simply produces different statements next time.
 */
internal object SourceText {
    private val marker = Regex("^]]>openui:([a-z]+)(\\?[^\\r\\n]*)?$")

    fun prepare(raw: String): String {
        var text = contentSection(raw)
        if (text.contains("```")) text = extractFences(text)
        return stripComments(text).trim()
    }

    fun closePending(text: String): String {
        val state = ScanState()
        state.scan(text)
        val closed = StringBuilder(text)
        if (state.quote != null) {
            if (state.escaped) closed.append('\\')
            closed.append(state.quote)
        }
        while (state.brackets.isNotEmpty()) closed.append(closingOf(state.brackets.removeLast()))
        return closed.toString()
    }

    fun endsIncomplete(text: String): Boolean {
        val state = ScanState()
        state.scan(text)
        return state.quote != null || state.brackets.isNotEmpty()
    }

    /**
     * Splits [prepared] at statement boundaries. [finished] means the host has ended the stream, so
     * a final newline no longer needs a following character to confirm the boundary (§4.1).
     */
    fun split(
        prepared: String,
        finished: Boolean,
    ): SplitResult {
        val completed = ArrayList<String>()
        val state = ScanState()
        var start = 0
        var index = 0
        while (index < prepared.length) {
            index = state.advance(prepared, index)
            if (prepared[index - 1] != '\n') continue
            when (boundaryAt(prepared, index, state, finished)) {
                Boundary.CONTINUE -> Unit
                Boundary.SPLIT -> {
                    completed += prepared.substring(start, index)
                    start = index
                }
                Boundary.TAIL -> return splitResult(completed, prepared.substring(start), prepared)
            }
        }
        // The tail stays pending at every stage: at stream end it is closed implicitly and then
        // promoted to a completed statement, which is what makes streamed and batch parses equal.
        return splitResult(completed, prepared.substring(start), prepared)
    }

    private fun splitResult(
        completed: List<String>,
        tail: String,
        prepared: String,
    ): SplitResult =
        SplitResult(
            completed = completed,
            pending = tail.takeIf { it.isNotBlank() },
            incomplete = endsIncomplete(prepared),
        )

    /**
     * Whether a newline ends the statement. A boundary is provisional until the next line's first
     * non-whitespace character has arrived, because a leading `?` would continue a ternary (§4.1).
     */
    private fun boundaryAt(
        prepared: String,
        index: Int,
        state: ScanState,
        finished: Boolean,
    ): Boundary {
        if (!state.atBoundary()) return Boundary.CONTINUE
        val next = nextSignificant(prepared, index) ?: return if (finished) Boundary.SPLIT else Boundary.TAIL
        return if (prepared[next] == '?') Boundary.CONTINUE else Boundary.SPLIT
    }

    private fun contentSection(raw: String): String {
        val lines = raw.split("\n")
        val markers = lines.withIndex().filter { (_, line) -> marker.matches(line.trimEnd('\r')) }
        if (markers.isEmpty()) return raw
        val contents =
            markers.filter { (_, line) ->
                marker.matchEntire(line.trimEnd('\r'))?.groupValues?.get(1) == "content"
            }
        if (contents.isEmpty()) return lines.take(markers.first().index).joinToString("\n")
        val start = contents.last().index + 1
        val end = markers.firstOrNull { it.index >= start }?.index ?: lines.size
        return lines.subList(start, minOf(end, lines.size)).joinToString("\n")
    }

    /** Fence contents joined with newlines; without any fence the text is used as written (§1.2). */
    private fun extractFences(text: String): String {
        val fenced = ArrayList<String>()
        val current = StringBuilder()
        var inFence = false
        var inString = false
        var sawFence = false
        for (line in text.split("\n")) {
            val fenceLine = line.startsWith("```")
            if (!inFence) {
                if (fenceLine) {
                    inFence = true
                    sawFence = true
                    inString = false
                    current.clear()
                }
            } else if (fenceLine && !inString) {
                // A backtick run only closes the fence outside a double-quoted string (§1.2).
                fenced += current.toString()
                inFence = false
            } else {
                if (current.isNotEmpty()) current.append('\n')
                current.append(line)
                inString = endsInDoubleQuote(line, inString)
            }
        }
        if (inFence) fenced += current.toString()
        return if (sawFence) fenced.joinToString("\n") else text
    }

    private fun endsInDoubleQuote(
        line: String,
        startsInString: Boolean,
    ): Boolean {
        var inString = startsInString
        var escaped = false
        for (c in line) {
            if (!inString) {
                if (c == '"') inString = true
            } else if (escaped) {
                escaped = false
            } else if (c == '\\') {
                escaped = true
            } else if (c == '"') {
                inString = false
            }
        }
        return inString
    }

    private fun stripComments(text: String): String {
        val out = StringBuilder(text.length)
        val state = CommentState()
        text.forEach { state.consume(it, out) }
        return out.toString()
    }

    private fun nextSignificant(
        text: String,
        from: Int,
    ): Int? {
        var index = from
        while (index < text.length && text[index].isWhitespace()) index++
        return index.takeIf { it < text.length }
    }

    private fun closingOf(open: Char): Char =
        when (open) {
            '(' -> ')'
            '[' -> ']'
            else -> '}'
        }

    private fun closes(
        open: Char,
        close: Char,
    ): Boolean = open == '(' && close == ')' || open == '[' && close == ']' || open == '{' && close == '}'

    private enum class Boundary { CONTINUE, SPLIT, TAIL }

    /** Tracks string, bracket and ternary state while walking source text. */
    private class ScanState {
        var quote: Char? = null
            private set
        var escaped: Boolean = false
            private set
        private var ternaryDepth: Int = 0
        val brackets = ArrayDeque<Char>()

        fun scan(text: String) {
            var index = 0
            while (index < text.length) index = advance(text, index)
        }

        /** A newline only ends a statement outside a string, a bracket pair and an open ternary. */
        fun atBoundary(): Boolean = quote == null && brackets.isEmpty() && ternaryDepth == 0

        /** Consumes one character and returns the next index. */
        fun advance(
            text: String,
            index: Int,
        ): Int {
            val c = text[index]
            if (quote != null) advanceInString(c) else advanceOutsideString(c)
            return index + 1
        }

        private fun advanceInString(c: Char) {
            when {
                escaped -> escaped = false
                c == '\\' -> escaped = true
                c == quote -> quote = null
            }
        }

        private fun advanceOutsideString(c: Char) {
            when (c) {
                '"', '\'' -> quote = c
                '(', '[', '{' -> brackets.addLast(c)
                ')', ']', '}' -> if (brackets.isNotEmpty() && closes(brackets.last(), c)) brackets.removeLast()
                '?' -> if (brackets.isEmpty()) ternaryDepth++
                ':' -> if (brackets.isEmpty() && ternaryDepth > 0) ternaryDepth--
            }
        }
    }
}

/**
 * Strings and comments are tracked together here because both hide the other's markers: `//` inside
 * a string is text, and a quote inside a comment is not a string.
 */
private class CommentState {
    private var quote: Char? = null
    private var escaped: Boolean = false
    private var inComment: Boolean = false
    private var pendingSlash: Boolean = false

    fun consume(
        c: Char,
        out: StringBuilder,
    ) {
        when {
            inComment -> endCommentAt(c, out)
            quote != null -> consumeInString(c, out)
            pendingSlash -> consumeAfterSlash(c, out)
            c == '/' -> pendingSlash = true
            c == '#' -> inComment = true
            c == '"' || c == '\'' -> openString(c, out)
            else -> out.append(c)
        }
    }

    private fun endCommentAt(
        c: Char,
        out: StringBuilder,
    ) {
        if (c != '\n') return
        inComment = false
        out.append(c)
    }

    private fun consumeInString(
        c: Char,
        out: StringBuilder,
    ) {
        out.append(c)
        when {
            escaped -> escaped = false
            c == '\\' -> escaped = true
            c == quote -> quote = null
        }
    }

    private fun consumeAfterSlash(
        c: Char,
        out: StringBuilder,
    ) {
        pendingSlash = false
        if (c == '/') {
            inComment = true
        } else {
            out.append('/')
            consume(c, out)
        }
    }

    private fun openString(
        c: Char,
        out: StringBuilder,
    ) {
        quote = c
        escaped = false
        out.append(c)
    }
}

internal data class SplitResult(
    val completed: List<String>,
    val pending: String?,
    val incomplete: Boolean,
)
