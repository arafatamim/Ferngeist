package com.tamimarafat.ferngeist.cleanup

import android.util.Log
import kotlinx.coroutines.delay
import java.io.IOException

/** Retrying a local store must not replay the operation that removed its data owner. */
internal suspend fun retryCleanup(
    store: String,
    error: Throwable,
): Boolean {
    if (error !is IOException) return false
    Log.w("TargetDataCleanup", "Could not clean $store", error)
    delay(CLEANUP_RETRY_DELAY_MS)
    return true
}

private const val CLEANUP_RETRY_DELAY_MS = 2_000L
