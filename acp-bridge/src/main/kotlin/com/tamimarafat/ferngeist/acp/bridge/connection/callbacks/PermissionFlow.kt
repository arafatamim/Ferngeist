package com.tamimarafat.ferngeist.acp.bridge.connection.callbacks

import com.agentclientprotocol.model.RequestPermissionOutcome
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.ConcurrentHashMap

internal class PermissionFlow {
    private val pendingPermissionRequests =
        ConcurrentHashMap<PermissionRequestKey, CompletableDeferred<RequestPermissionOutcome>>()

    fun addPending(
        toolCallId: String,
        sessionId: String,
        deferred: CompletableDeferred<RequestPermissionOutcome>,
    ) {
        pendingPermissionRequests[PermissionRequestKey(sessionId, toolCallId)] = deferred
    }

    fun takePending(
        sessionId: String,
        toolCallId: String,
    ): CompletableDeferred<RequestPermissionOutcome>? =
        pendingPermissionRequests.remove(PermissionRequestKey(sessionId, toolCallId))

    // Explicit iterator with remove() to avoid ConcurrentModificationException
    // from mutating the ConcurrentHashMap during iteration.
    fun cancelAll() {
        val iterator = pendingPermissionRequests.entries.iterator()
        while (iterator.hasNext()) {
            iterator.next().value.cancel()
            iterator.remove()
        }
    }

    // Single-pass iteration: avoids snapshot + second pass by filtering and
    // removing matching entries in one loop using explicit iterator.remove().
    fun cancelForSession(sessionId: String) {
        val iterator = pendingPermissionRequests.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key.sessionId != sessionId) continue
            entry.value.cancel()
            iterator.remove()
        }
    }
}

private data class PermissionRequestKey(
    val sessionId: String,
    val toolCallId: String,
)
