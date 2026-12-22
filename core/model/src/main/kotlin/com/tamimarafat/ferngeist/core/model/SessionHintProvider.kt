package com.tamimarafat.ferngeist.core.model

/**
 * Text prepended to a chat's first prompt that is not a slash command, telling the agent what the client can render.
 * [hint] is the raw body; [SessionHint] owns the tags that frame it.
 */
interface SessionHintProvider {
    val hint: String
}
