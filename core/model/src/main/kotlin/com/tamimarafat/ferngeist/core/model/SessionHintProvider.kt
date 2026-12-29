package com.tamimarafat.ferngeist.core.model

/**
 * Tells the agent what the client can render, in the session's system prompt, or in front of the chat's first
 * prompt that is not a slash command when the agent takes no system prompt.
 * [hint] is the raw body; [SessionHint] owns the tags that frame it.
 */
interface SessionHintProvider {
    val hint: String
}
