package com.tamimarafat.ferngeist.acp.bridge.session

import com.agentclientprotocol.model.ContentBlock

/** Start marker of the Ferngeist-only UI hint appended to a session's first prompt. */
internal const val OPENUI_HINT_START = "<ferngeist_openui_hint>"

/** End marker of the UI hint; the reducer strips it from any prompt echo before display. */
internal const val OPENUI_HINT_END = "</ferngeist_openui_hint>"

/**
 * Short, hidden prompt addition teaching the agent the optional `openui` fenced JSON block.
 * Kept compact and self-contained: it is message text, so no ACP event, database or gateway
 * change is needed. The text answer remains complete without a component.
 */
internal val OPENUI_HINT =
    """
    $OPENUI_HINT_START
    You may add optional interactive components by putting a fenced `openui` JSON block in your reply. Keep the prose answer complete on its own; a component may not render.
    Chart: {"type":"chart","chart":"line"|"bar","title":"...","unit":"...","series":[{"name":"...","points":[{"label":"...","value":12.3}]}]}
    Architecture map: {"type":"architecture","title":"...","modules":[{"id":"...","name":"...","file":"relative/path","why":"..."}],"relations":[{"from":"id","to":"id","label":"..."}]}
    Suggested replies (put last): {"type":"suggested_replies","replies":["..."]}
    Several components may be combined as {"components":[...]}.
    $OPENUI_HINT_END
    """.trimIndent()

/** Appends [OPENUI_HINT] to a first prompt, preserving the user's own text before it. */
internal fun String.withOpenUiHint(): String = if (isBlank()) OPENUI_HINT else "$this\n\n$OPENUI_HINT"

/** Removes the exact hint suffix from a prompt echo; any other user text is unchanged. */
internal fun String.withoutOpenUiHint(): String {
    val start = lastIndexOf(OPENUI_HINT_START)
    if (start < 0) return this
    val tail = substring(start).replace("\r\n", "\n")
    if (!tail.startsWith(OPENUI_HINT)) return this
    val head = substring(0, start)
    return head.removeSuffix("\r\n\r\n").removeSuffix("\n\n")
}

/** Strips the hint from one echoed text block, leaving other block types untouched. */
internal fun ContentBlock.withoutOpenUiHint(): ContentBlock =
    if (this is ContentBlock.Text) copy(text = text.withoutOpenUiHint()) else this

/**
 * Normalizes echoed prompt blocks so a Ferngeist-only hint never enters a user bubble.
 * A text block that only carried the hint is dropped rather than left as an empty bubble.
 */
internal fun List<ContentBlock>.withoutOpenUiHint(): List<ContentBlock> =
    mapNotNull { block ->
        val cleaned = block.withoutOpenUiHint()
        val emptiedHint =
            block is ContentBlock.Text &&
                block.text.contains(OPENUI_HINT_START) &&
                cleaned is ContentBlock.Text &&
                cleaned.text.isEmpty()
        cleaned.takeUnless { emptiedHint }
    }
