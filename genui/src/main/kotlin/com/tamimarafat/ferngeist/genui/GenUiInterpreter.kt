package com.tamimarafat.ferngeist.genui

/**
 * What one rendering of a program sees: the entry tree, what was dropped, and whether the text is
 * still growing. The harness compares this against `expected.json`; a renderer needs only [root],
 * [errors] and [incomplete], so the rest stays in the module.
 */
data class GenUiSnapshot(
    val root: GenUiValue.Component?,
    val errors: List<GenUiError>,
    internal val unresolved: List<String>,
    internal val orphans: List<String>,
    /** The input ended inside an unclosed string or bracket, so it is still being written. */
    val incomplete: Boolean,
    internal val state: Map<String, GenUiValue>,
)

/**
 * The client's only seam: [update] takes the whole text seen so far, so a batch parse is the same
 * call with `finished = true`, which is the equality §4.7 requires — there is no second code path
 * that could disagree.
 */
class GenUiInterpreter(
    private val library: GenUiLibrary,
) {
    /**
     * Interprets [text] as the complete source; a later call without [finished] reopens what a
     * finished call closed, and text that is not an extension of the previous call replaces it.
     *
     * shortcut: every call re-parses the whole text (O(n^2) over a stream), upgrade when a fence
     * needs incremental parsing.
     */
    fun update(
        text: String,
        finished: Boolean,
    ): GenUiSnapshot {
        val prepared = SourceText.prepare(text)
        val split = SourceText.split(prepared, finished)
        val statements = ArrayList<Statement>()
        split.completed.mapNotNullTo(statements) { StatementParser.parse(it) }
        split.pending?.let { tail -> addPending(statements, tail, split.completed, finished) }

        val snapshot = Evaluation(library, statements, finished).evaluate(split.incomplete)
        return if (finished && statements.isEmpty() && prepared.isNotEmpty()) {
            snapshot.copy(errors = listOf(GenUiError(GenUiErrorCode.PARSE_FAILED)))
        } else {
            snapshot
        }
    }

    /**
     * Rule 3: a tail that only parses because it was closed implicitly never replaces a completed
     * statement of the same name. At stream end it is a completed statement, redefinitions included.
     */
    private fun addPending(
        statements: MutableList<Statement>,
        tail: String,
        completed: List<String>,
        finished: Boolean,
    ) {
        val closed = SourceText.closePending(tail)
        val pending = StatementParser.parse(closed) ?: return
        if (!finished && closed != tail) {
            val shadows = completed.mapNotNull { StatementParser.parse(it) }.any { it.name == pending.name }
            if (shadows) return
        }
        statements += pending
    }
}
