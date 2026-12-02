package com.tamimarafat.ferngeist.feature.chat

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.tamimarafat.ferngeist.core.common.IoDispatcher
import com.tamimarafat.ferngeist.core.model.store.TargetDataAccess
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

private const val SCROLL_KEY_PREFIX = "scroll."

private val Context.chatScrollDataStore by preferencesDataStore(name = "ferngeist_chat_scroll")

interface ChatScrollStateStore {
    suspend fun restore(
        serverId: String,
        sessionId: String,
    ): ChatScrollSnapshot?

    suspend fun save(
        serverId: String,
        sessionId: String,
        snapshot: ChatScrollSnapshot,
    )

    /** Discards the deleted session's position and any late saves from its screen. */
    suspend fun clear(
        serverId: String,
        sessionId: String,
    )

    suspend fun retainTargets(ids: Set<String>)
}

@Singleton
class DataStoreChatScrollStateStore
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
        private val targetData: TargetDataAccess,
    ) : ChatScrollStateStore {
        // An open screen can still emit a debounced position after its session is deleted.
        private val removedSessions = mutableSetOf<Pair<String, String>>()

        override suspend fun restore(
            serverId: String,
            sessionId: String,
        ): ChatScrollSnapshot? =
            withContext(ioDispatcher) {
                context.chatScrollDataStore.data
                    .map { prefs ->
                        val prefix = "$SCROLL_KEY_PREFIX$serverId.$sessionId."
                        val savedAt = prefs[longPreferencesKey("${prefix}savedAt")] ?: return@map null
                        ChatScrollSnapshot(
                            anchorMessageId = prefs[stringPreferencesKey("${prefix}anchor")],
                            firstVisibleItemIndex = prefs[intPreferencesKey("${prefix}index")] ?: 0,
                            firstVisibleItemScrollOffset = prefs[intPreferencesKey("${prefix}offset")] ?: 0,
                            isFollowing = prefs[booleanPreferencesKey("${prefix}following")] ?: true,
                            savedAt = savedAt,
                            containerWidthDp = prefs[intPreferencesKey("${prefix}widthDp")] ?: 0,
                        )
                    }.first()
            }

        override suspend fun save(
            serverId: String,
            sessionId: String,
            snapshot: ChatScrollSnapshot,
        ) {
            targetData.write(serverId) {
                withContext(ioDispatcher) {
                    context.chatScrollDataStore.edit { prefs ->
                        if ((serverId to sessionId) in removedSessions) return@edit
                        val prefix = "$SCROLL_KEY_PREFIX$serverId.$sessionId."
                        val anchorKey = stringPreferencesKey("${prefix}anchor")
                        if (snapshot.anchorMessageId != null) {
                            prefs[anchorKey] = snapshot.anchorMessageId
                        } else {
                            prefs.remove(anchorKey)
                        }
                        prefs[intPreferencesKey("${prefix}index")] = snapshot.firstVisibleItemIndex
                        prefs[intPreferencesKey("${prefix}offset")] = snapshot.firstVisibleItemScrollOffset
                        prefs[booleanPreferencesKey("${prefix}following")] = snapshot.isFollowing
                        prefs[longPreferencesKey("${prefix}savedAt")] = snapshot.savedAt
                        prefs[intPreferencesKey("${prefix}widthDp")] = snapshot.containerWidthDp
                    }
                }
            }
        }

        override suspend fun clear(
            serverId: String,
            sessionId: String,
        ) {
            withContext(ioDispatcher) {
                context.chatScrollDataStore.edit { prefs ->
                    removedSessions.add(serverId to sessionId)
                    val sessionKey = "$SCROLL_KEY_PREFIX$serverId.$sessionId"
                    prefs
                        .asMap()
                        .keys
                        .filter { it.name.substringBeforeLast('.') == sessionKey }
                        .forEach { prefs.remove(it) }
                }
            }
        }

        override suspend fun retainTargets(ids: Set<String>) {
            withContext(ioDispatcher) {
                context.chatScrollDataStore.edit { prefs ->
                    removedSessions.removeAll { (serverId, _) -> serverId !in ids }
                    prefs
                        .asMap()
                        .keys
                        .filter { key ->
                            key.name.startsWith(SCROLL_KEY_PREFIX) &&
                                key.name.removePrefix(SCROLL_KEY_PREFIX).substringBefore('.') !in ids
                        }.forEach { prefs.remove(it) }
                }
            }
        }
    }
