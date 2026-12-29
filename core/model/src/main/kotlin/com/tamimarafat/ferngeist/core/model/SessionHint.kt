package com.tamimarafat.ferngeist.core.model

/**
 * The one owner of how a session hint is framed on the wire: the provider supplies the body,
 * this class adds the instruction tags the agent sees and removes them from echoed user text.
 * The gateway knows the same tags and keeps such blocks out of what it sends back.
 */
object SessionHint {
    private const val MARKER = "<ferngeist-instructions>"
    private const val END_MARKER = "</ferngeist-instructions>"

    /** [body] wrapped in the instruction tags, for the system prompt or the front of the first prompt. */
    fun wrap(body: String): String = "$MARKER\n${body.trimEnd()}\n$END_MARKER"

    /** [text] without the complete tagged span it opens with. Tags anywhere else are the user's own words. */
    fun strip(text: String): String {
        val end = if (text.trimStart().startsWith(MARKER)) text.indexOf(END_MARKER) else -1
        return if (end < 0) text else text.substring(end + END_MARKER.length).trim()
    }

    /**
     * [title], or null when it is the hint: an agent that names a chat after its first prompt
     * reports the hint instead, usually cut before the end tag, so [strip] cannot remove it.
     */
    fun titleOrNull(title: String?): String? = title?.takeUnless { it.trimStart().startsWith(MARKER) }
}
