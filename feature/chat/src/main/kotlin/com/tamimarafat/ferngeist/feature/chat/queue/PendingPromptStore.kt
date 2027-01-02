package com.tamimarafat.ferngeist.feature.chat.queue

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.tamimarafat.ferngeist.core.common.IoDispatcher
import com.tamimarafat.ferngeist.core.common.store.retainTargetKeys
import com.tamimarafat.ferngeist.core.model.QueuedPromptRecord
import com.tamimarafat.ferngeist.core.model.store.TargetDataAccess
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private const val PENDING_KEY_PREFIX = "pending."

private val Context.pendingPromptDataStore by preferencesDataStore(name = "ferngeist_pending_prompts")

/**
 * Durability for prompts that were queued for a chat but not yet delivered to the agent.
 *
 * Unlike the transcript itself — which is owned by the server and reloaded on re-entry —
 * a queued prompt exists only locally, so it must outlive the chat screen's view model.
 */
interface PendingPromptStore {
    /** Returns the queued prompts for the chat, in queue order, or an empty list. */
    suspend fun restore(
        serverId: String,
        sessionId: String,
    ): List<QueuedPromptRecord>

    /** Replaces the stored queue for the chat. An empty list removes the entry entirely. */
    suspend fun save(
        serverId: String,
        sessionId: String,
        records: List<QueuedPromptRecord>,
    )

    /** Puts [record] in place of the one with its client id, or last in the chat's queue. */
    suspend fun put(
        serverId: String,
        sessionId: String,
        record: QueuedPromptRecord,
    )

    /** Drops the prompt with [clientId] from the chat's queue. */
    suspend fun remove(
        serverId: String,
        sessionId: String,
        clientId: String,
    )

    suspend fun retainTargets(ids: Set<String>)
}

/**
 * DataStore-backed [PendingPromptStore].
 *
 * ### Storage layout
 *
 * ```text
 * ferngeist_pending_prompts (DataStore)
 * ├── pending.server-1:session-a -> JSON list of QueuedPromptRecord
 * ├── pending.server-1:session-b -> JSON list
 * └── ...
 * ```
 *
 * One key per chat; a chat with a drained queue has no key at all.
 */
@Singleton
class DataStorePendingPromptStore
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val json: Json,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
        private val targetData: TargetDataAccess,
    ) : PendingPromptStore {
        override suspend fun restore(
            serverId: String,
            sessionId: String,
        ): List<QueuedPromptRecord> =
            withContext(ioDispatcher) {
                context.pendingPromptDataStore.data
                    .map { prefs -> prefs.queue(queueKey(serverId, sessionId)) }
                    .first()
            }

        override suspend fun save(
            serverId: String,
            sessionId: String,
            records: List<QueuedPromptRecord>,
        ) = edit(serverId, sessionId) { records }

        override suspend fun put(
            serverId: String,
            sessionId: String,
            record: QueuedPromptRecord,
        ) = edit(serverId, sessionId) { key ->
            val records = queue(key)
            val index = records.indexOfFirst { it.clientId == record.clientId }
            if (index < 0) records + record else records.toMutableList().apply { this[index] = record }
        }

        override suspend fun remove(
            serverId: String,
            sessionId: String,
            clientId: String,
        ) = edit(serverId, sessionId) { key -> queue(key).filterNot { it.clientId == clientId } }

        /** Stores what [change] makes of the chat's queue, as one atomic write. */
        private suspend fun edit(
            serverId: String,
            sessionId: String,
            change: MutablePreferences.(key: Preferences.Key<String>) -> List<QueuedPromptRecord>,
        ) {
            targetData.write(serverId) {
                withContext(ioDispatcher) {
                    context.pendingPromptDataStore.edit { prefs ->
                        val key = queueKey(serverId, sessionId)
                        val records = prefs.change(key)
                        if (records.isEmpty()) {
                            // A drained queue leaves no residue behind.
                            prefs.remove(key)
                        } else {
                            prefs[key] = json.encodeToString(records)
                        }
                    }
                }
            }
        }

        private fun Preferences.queue(key: Preferences.Key<String>): List<QueuedPromptRecord> =
            this[key]?.let { json.decodeFromString<List<QueuedPromptRecord>>(it) }.orEmpty()

        override suspend fun retainTargets(ids: Set<String>) {
            context.pendingPromptDataStore.edit { prefs ->
                prefs.retainTargetKeys(PENDING_KEY_PREFIX, ids) { it.substringBefore('.') }
            }
        }

        private fun queueKey(
            serverId: String,
            sessionId: String,
        ): Preferences.Key<String> = stringPreferencesKey("$PENDING_KEY_PREFIX$serverId.$sessionId")
    }

@Module
@InstallIn(SingletonComponent::class)
interface PendingPromptModule {
    @Binds
    @Singleton
    fun bindPendingPromptStore(impl: DataStorePendingPromptStore): PendingPromptStore
}
