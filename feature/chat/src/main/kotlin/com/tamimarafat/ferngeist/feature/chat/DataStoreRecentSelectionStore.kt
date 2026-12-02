package com.tamimarafat.ferngeist.feature.chat

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.tamimarafat.ferngeist.core.model.store.TargetDataAccess
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private const val MAX_RECENT = 5

/**
 * Internal DataStore key prefix used for all recent-selection entries.
 *
 * Full key format: `"recent_selection:" + callerKey`
 * where [callerKey] is the [key] parameter passed to [DataStoreRecentSelectionStore] methods.
 *
 * e.g. `"recent_selection:commands:server-abc:"` or `"recent_selection:config_option:server-abc:opt-1"`
 */
private const val STORE_KEY_PREFIX = "recent_selection:"

private val Context.recentSelectionDataStore by preferencesDataStore(name = "ferngeist_recent_selections")

/**
 * DataStore-backed [RecentSelectionStore].
 *
 * ### Key format convention
 *
 * The delimiter after a target ID keeps cleanup scoped to that target even
 * when one ID is a prefix of another.
 *
 * ### Storage layout
 *
 * ```text
 * ferngeist_recent_selections (DataStore)
 * ├── recent_selection:commands:server-1:  -> JSON list (max 5)
 * ├── recent_selection:commands:server-2:  -> JSON list
 * ├── recent_selection:config_option:server-1:opt-a -> JSON list
 * └── ...
 * ```
 */
@Singleton
class DataStoreRecentSelectionStore
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val json: Json,
        private val targetData: TargetDataAccess,
    ) : RecentSelectionStore {
        override fun getRecentSelections(key: String): Flow<List<String>> =
            context.recentSelectionDataStore.data.map { prefs ->
                prefs[stringPreferencesKey(STORE_KEY_PREFIX + key)]
                    ?.let { json.decodeFromString<List<String>>(it) }
                    .orEmpty()
            }

        /**
         * Prepends [value] to the list for [key], removes any duplicate, and caps at [MAX_RECENT].
         *
         * If the current stored list already contains the value, it is moved to the front
         * (MRU bumping) rather than appended.
         */
        override suspend fun addSelection(
            key: String,
            value: String,
        ) {
            targetData.write(selectionTargetId(STORE_KEY_PREFIX + key) ?: return) {
                context.recentSelectionDataStore.edit { prefs ->
                    val prefKey = stringPreferencesKey(STORE_KEY_PREFIX + key)
                    val current =
                        prefs[prefKey]
                            ?.let { json.decodeFromString<List<String>>(it) }
                            .orEmpty()
                    val updated = (listOf(value) + current.filter { it != value }).take(MAX_RECENT)
                    prefs[prefKey] = json.encodeToString(updated)
                }
            }
        }

        /** Removes command and config-option recents without enumerating option IDs. */
        override suspend fun retainTargets(ids: Set<String>) {
            context.recentSelectionDataStore.edit { prefs ->
                prefs
                    .asMap()
                    .keys
                    .filter { key ->
                        val target = selectionTargetId(key.name)
                        target != null && target !in ids
                    }.forEach { prefs.remove(it) }
            }
        }
    }

private fun selectionTargetId(name: String): String? {
    if (!name.startsWith(STORE_KEY_PREFIX)) return null
    val key = name.removePrefix(STORE_KEY_PREFIX)
    val namespace = key.substringBefore(':')
    if (namespace != "commands" && namespace != "config_option") return null
    return key.substringAfter(':').substringBefore(':')
}

@Module
@InstallIn(SingletonComponent::class)
interface RecentSelectionModule {
    @Binds
    @Singleton
    fun bindRecentSelectionStore(impl: DataStoreRecentSelectionStore): RecentSelectionStore
}
