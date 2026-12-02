package com.tamimarafat.ferngeist.feature.serverlist.consent

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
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

private val Context.consentDataStore by preferencesDataStore(name = "agent_launch_consent")

@Singleton
class AgentLaunchConsentStoreImpl
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
        private val targetData: TargetDataAccess,
    ) : AgentLaunchConsentStore {
        private val dataStore get() = context.consentDataStore

        override val consentedKeys =
            dataStore.data.map { prefs -> grantedConsentKeys(prefs.asMap()) }

        override suspend fun hasConsent(key: String): Boolean =
            withContext(ioDispatcher) {
                dataStore.data
                    .map { prefs ->
                        prefs[booleanPreferencesKey(consentKeyName(key))] ?: false
                    }.first()
            }

        override suspend fun setConsent(
            key: String,
            granted: Boolean,
        ) {
            targetData.writeConsent(key) {
                withContext(ioDispatcher) {
                    dataStore.edit { prefs ->
                        prefs[booleanPreferencesKey(consentKeyName(key))] = granted
                    }
                }
            }
        }

        override suspend fun retainTargets(consentKeys: Set<String>) {
            withContext(ioDispatcher) {
                dataStore.edit { prefs ->
                    val retained = consentKeys.mapTo(HashSet(), ::consentKeyName)
                    prefs
                        .asMap()
                        .keys
                        .filter { it.name.startsWith(CONSENT_PREFIX) && it.name !in retained }
                        .forEach { prefs.remove(it) }
                }
            }
        }

        private fun consentKeyName(key: String): String = "$CONSENT_PREFIX$key"
    }

private const val CONSENT_PREFIX = "consent."

/** The consent keys granted in [prefs]; the prefix is the persisted format, parsed only here. */
internal fun grantedConsentKeys(prefs: Map<Preferences.Key<*>, Any>): Set<String> =
    prefs
        .filter { (key, value) -> key.name.startsWith(CONSENT_PREFIX) && value == true }
        .keys
        .mapTo(mutableSetOf()) { key -> key.name.removePrefix(CONSENT_PREFIX) }
