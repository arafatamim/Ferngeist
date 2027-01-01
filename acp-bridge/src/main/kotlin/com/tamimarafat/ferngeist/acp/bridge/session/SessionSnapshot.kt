package com.tamimarafat.ferngeist.acp.bridge.session

import com.tamimarafat.ferngeist.core.model.ChatElicitationRequest
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.ReplayProgress
import com.tamimarafat.ferngeist.core.model.TurnStatus
import kotlinx.serialization.Serializable
import kotlin.time.ComparableTimeMark

enum class SessionLoadState {
    IDLE,
    HYDRATING,
    READY,
    FAILED,
}

@Serializable
data class SessionUsage(
    val promptTokens: Long? = null,
    val completionTokens: Long? = null,
    val totalTokens: Long? = null,
    val cachedReadTokens: Long? = null,
    val contextWindowTokens: Long? = null,
    val costAmount: Double? = null,
    val costCurrency: String? = null,
)

data class SessionSnapshot(
    val sessionId: String,
    val loadState: SessionLoadState = SessionLoadState.IDLE,
    val messages: List<ChatMessage> = emptyList(),
    val isStreaming: Boolean = false,
    val usage: SessionUsage? = null,
    val availableCommands: List<CommandInfo> = emptyList(),
    val commandsAdvertised: Boolean = false,
    val configOptions: List<SessionConfigOption> = emptyList(),
    val error: String? = null,
    val title: String? = null,
    val pendingElicitations: List<ChatElicitationRequest> = emptyList(),
    /** Derived from the live turn and its explicit outcome; see [TurnStatus]. */
    val turnStatus: TurnStatus = TurnStatus.UNKNOWN,
    val turnStatusSince: ComparableTimeMark? = null,
    val turnSettledAt: ComparableTimeMark? = null,
    /** Identity of the terminal event within this runtime, independent of conflated streaming updates. */
    val turnCompletionSequence: Long = 0,
    /** See [com.tamimarafat.ferngeist.core.model.ChatSessionSnapshot.dropsRepeatPrompts]. */
    val dropsRepeatPrompts: Boolean? = false,
    /** See [com.tamimarafat.ferngeist.core.model.ChatSessionSnapshot.historyGap]. */
    val historyGap: Boolean = false,
    /** See [com.tamimarafat.ferngeist.core.model.ChatSessionSnapshot.turnUnresolved]. */
    val turnUnresolved: Boolean = false,
    /** How far the running `session/load` replay is; read only while HYDRATING. */
    val replay: ReplayProgress = ReplayProgress(),
    /** See [com.tamimarafat.ferngeist.core.model.ChatSessionSnapshot.hasOlderHistory]. */
    val hasOlderHistory: Boolean = false,
)
