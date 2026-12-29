package com.tamimarafat.ferngeist.core.model

import com.agentclientprotocol.model.ContentBlock
import kotlinx.serialization.Serializable

/**
 * A context compaction the agent reported. It is a [ChatMessage.Role.SYSTEM] entry of the
 * transcript, which keeps the place it first arrived at while later updates patch it.
 */
@Serializable
data class ChatCompaction(
    /** The agent's id, unique within its session. */
    val id: String,
    /** The wire status; an unknown value is kept as sent. */
    val status: String = IN_PROGRESS,
    val summary: List<ContentBlock> = emptyList(),
    val error: String? = null,
) {
    companion object {
        const val IN_PROGRESS = "in_progress"
        const val COMPLETED = "completed"
        const val FAILED = "failed"
        const val CANCELLED = "cancelled"
    }
}
