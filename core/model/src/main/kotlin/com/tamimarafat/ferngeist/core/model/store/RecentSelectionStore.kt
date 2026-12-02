package com.tamimarafat.ferngeist.core.model.store

import kotlinx.coroutines.flow.Flow

interface RecentSelectionStore {
    fun getRecentSelections(key: String): Flow<List<String>>

    suspend fun addSelection(
        key: String,
        value: String,
    )

    /** Drops the selections for targets no longer registered. */
    suspend fun retainTargets(ids: Set<String>)
}
