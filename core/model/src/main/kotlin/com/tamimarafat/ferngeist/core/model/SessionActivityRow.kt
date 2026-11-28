package com.tamimarafat.ferngeist.core.model

/** A catalog chat with its routing and presentation from the same observation. */
data class SessionActivityRow(
    val summary: SessionSummary,
    val target: LaunchableTarget,
    val activity: TurnActivity,
    val projectPath: String?,
    val worktreePath: String?,
    val canResume: Boolean,
)

fun <T> sessionActivityOrder(
    status: (T) -> TurnStatus,
    updatedAt: (T) -> Long?,
    targetId: (T) -> String,
    sessionId: (T) -> String,
): Comparator<T> =
    compareByDescending<T> { status(it) in activeStatuses }
        .thenByDescending(updatedAt)
        .thenBy(targetId)
        .thenBy(sessionId)

private val activeStatuses = setOf(TurnStatus.WORKING, TurnStatus.NEEDS_ATTENTION)
