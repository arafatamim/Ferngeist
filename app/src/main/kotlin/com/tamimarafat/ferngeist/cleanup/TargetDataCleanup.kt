package com.tamimarafat.ferngeist.cleanup

import com.tamimarafat.ferngeist.acp.bridge.catalog.project.ProjectCatalog
import com.tamimarafat.ferngeist.acp.bridge.hub.ChatConnectionHub
import com.tamimarafat.ferngeist.core.model.repository.LaunchableTargetSessionSettingsRepository
import com.tamimarafat.ferngeist.core.model.repository.TurnTimingRepository
import com.tamimarafat.ferngeist.core.model.store.AuthEnvValueStore
import com.tamimarafat.ferngeist.core.model.store.RecentCwdStore
import com.tamimarafat.ferngeist.core.model.store.RecentSelectionStore
import com.tamimarafat.ferngeist.feature.chat.ChatScrollStateStore
import com.tamimarafat.ferngeist.feature.chat.activity.PhoneTurnClock
import com.tamimarafat.ferngeist.feature.chat.queue.PendingPromptStore
import com.tamimarafat.ferngeist.feature.serverlist.consent.AgentLaunchConsentStore
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import javax.inject.Inject

internal class TargetDataCleanup
    @Inject
    constructor(
        private val registry: TargetRegistry,
        private val hub: ChatConnectionHub,
        private val catalog: ProjectCatalog,
        private val preferences: TargetPreferences,
        private val settings: LaunchableTargetSessionSettingsRepository,
        private val timings: TurnTimingRepository,
    ) {
        suspend fun observe(): Unit =
            coroutineScope {
                val changes =
                    registry
                        .changes()
                        .retryWhen { error, _ -> retryCleanup("target registry", error) }
                        .shareIn(this, SharingStarted.Eagerly, replay = 1)
                val tasks =
                    preferences.tasks() +
                        listOf(
                            TargetCleanupTask("chat state") { hub.retainServers(it.ids) },
                            TargetCleanupTask("session listings") { catalog.retainTargets(it.ids, it.gatewayAgents) },
                            TargetCleanupTask("session settings") { settings.retainTargets(it.ids) },
                            TargetCleanupTask("turn timings") { timings.retainTargets(it.ids) },
                        )
                // A bad file must not block cleanup of another store or the next registry change.
                tasks.forEach { task ->
                    launch {
                        changes
                            .onEach { registry.reconcile(task.retain) }
                            .retryWhen { error, _ -> retryCleanup(task.name, error) }
                            .collect()
                    }
                }
            }
    }

internal class TargetPreferences
    @Inject
    constructor(
        private val authEnv: AuthEnvValueStore,
        private val launchConsent: AgentLaunchConsentStore,
        private val recentCwds: RecentCwdStore,
        private val recentSelections: RecentSelectionStore,
        private val chat: ChatTargetStores,
    ) {
        fun tasks(): List<TargetCleanupTask> =
            listOf(
                TargetCleanupTask("auth environment") { authEnv.retainTargets(it.ids + it.gatewayAgents.keys) },
                TargetCleanupTask("launch consent") { launchConsent.retainTargets(it.consentKeys) },
                TargetCleanupTask("recent directories") { recentCwds.retainTargets(it.ids) },
                TargetCleanupTask("recent selections") { recentSelections.retainTargets(it.ids) },
                TargetCleanupTask("scroll positions") { chat.scroll.retainTargets(it.ids) },
                TargetCleanupTask("queued prompts") { chat.pendingPrompts.retainTargets(it.ids) },
                TargetCleanupTask("phone turns") { chat.phoneTurns.retainTargets(it.ids) },
            )
    }

internal class ChatTargetStores
    @Inject
    constructor(
        val scroll: ChatScrollStateStore,
        val pendingPrompts: PendingPromptStore,
        val phoneTurns: PhoneTurnClock,
    )

internal data class TargetCleanupTask(
    val name: String,
    val retain: suspend (RegisteredTargets) -> Unit,
)
