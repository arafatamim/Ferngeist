package com.tamimarafat.ferngeist.feature.chat

import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.TurnKey
import com.tamimarafat.ferngeist.core.model.TurnTiming
import com.tamimarafat.ferngeist.core.model.content

/** The reply that closes each turn, by id, to its turn: the last assistant message before the next prompt. */
internal fun List<ChatMessage>.turnKeys(): Map<String, TurnKey> {
    val replies = HashMap<TurnKey, String>()
    var turn: TurnKey? = null
    var prompts = 0
    forEach { message ->
        when (message.role) {
            ChatMessage.Role.USER -> turn = TurnKey(prompts++, message.content.trim().hashCode())
            ChatMessage.Role.ASSISTANT -> turn?.let { replies[it] = message.id }
            ChatMessage.Role.SYSTEM -> Unit
        }
    }
    return replies.entries.associate { (key, id) -> id to key }
}

/**
 * Each prompt, by id, to its turn: the key a replay gives the same prompt under a new id. A [partial]
 * transcript does not know a prompt's number in the session, which [UNNUMBERED] stands for.
 */
internal fun List<ChatMessage>.promptKeys(partial: Boolean = false): Map<String, TurnKey> =
    filter { it.role == ChatMessage.Role.USER }
        .withIndex()
        .associate { (index, prompt) ->
            prompt.id to TurnKey(if (partial) UNNUMBERED else index, prompt.content.trim().hashCode())
        }

/** Whether two keys can name one prompt: same text, and the same number where both have one. */
internal fun TurnKey.isSamePrompt(other: TurnKey): Boolean =
    promptHash == other.promptHash && (index == other.index || index == UNNUMBERED || other.index == UNNUMBERED)

private const val UNNUMBERED = -1

/** Puts [stored] times back on replies a replay brought back without them. */
internal fun List<ChatMessage>.withStoredTurns(
    keys: Map<String, TurnKey>,
    stored: Map<TurnKey, TurnTiming>,
): List<ChatMessage> {
    if (stored.isEmpty()) return this
    return map { message ->
        if (message.turn != null) return@map message
        keys[message.id]?.let(stored::get)?.let { message.copy(turn = it) } ?: message
    }
}

/** Times stamped live that [stored] does not hold yet. */
internal fun List<ChatMessage>.unstoredTurns(
    keys: Map<String, TurnKey>,
    stored: Map<TurnKey, TurnTiming>,
): Map<TurnKey, TurnTiming> =
    mapNotNull { message ->
        val key = keys[message.id] ?: return@mapNotNull null
        message.turn?.takeIf { stored[key] != it }?.let { key to it }
    }.toMap()
