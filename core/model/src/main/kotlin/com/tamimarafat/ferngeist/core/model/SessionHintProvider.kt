package com.tamimarafat.ferngeist.core.model

/**
 * Text prepended to the first prompt of a chat, telling the agent what the client can render.
 * [hint] is the raw body; [SessionHint] owns the tags that frame it.
 */
interface SessionHintProvider {
    val hint: String
}
