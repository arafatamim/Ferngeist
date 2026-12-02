package com.tamimarafat.ferngeist.core.model.store

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serializes target registration with writes and pruning of target-owned data. */
class TargetDataLock {
    private val mutex = Mutex()

    suspend fun <T> withLock(action: suspend () -> T): T = mutex.withLock { action() }
}

class TargetDataAccess(
    private val lock: TargetDataLock,
    private val isRegistered: suspend (String) -> Boolean,
    private val hasConsentBinding: suspend (String) -> Boolean,
) {
    /** A write queued behind target removal must never recreate that target's data. */
    suspend fun write(
        targetId: String,
        action: suspend () -> Unit,
    ) {
        lock.withLock {
            if (isRegistered(targetId)) action()
        }
    }

    suspend fun writeConsent(
        key: String,
        action: suspend () -> Unit,
    ) {
        lock.withLock {
            if (hasConsentBinding(key)) action()
        }
    }
}
