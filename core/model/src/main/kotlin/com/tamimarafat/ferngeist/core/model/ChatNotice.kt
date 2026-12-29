package com.tamimarafat.ferngeist.core.model

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * An advisory from the agent, kept as a [ChatMessage.Role.SYSTEM] entry of the transcript where it
 * arrived. History replay does not bring it back.
 */
@Serializable
data class ChatNotice(
    /** The wire severity; an unknown value is kept as sent. */
    val severity: String,
    val title: String,
    val description: String? = null,
    /** Two notices with the same words are two occurrences. */
    val id: String = UUID.randomUUID().toString(),
) {
    companion object {
        const val INFO = "info"
        const val WARNING = "warning"
        const val ERROR = "error"
    }
}
