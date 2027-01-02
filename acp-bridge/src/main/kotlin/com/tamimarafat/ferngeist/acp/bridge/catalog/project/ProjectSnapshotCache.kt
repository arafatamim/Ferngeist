package com.tamimarafat.ferngeist.acp.bridge.catalog.project

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/** Hydrates the catalog once and publishes mutations only after their disk write succeeds. */
internal class ProjectSnapshotCache(
    private val store: ProjectSnapshotStore,
    scope: CoroutineScope,
    ioDispatcher: CoroutineDispatcher,
) {
    val writes = Mutex()
    private val snapshots = MutableStateFlow<Map<String, ProjectSnapshot>?>(null)
    val state: StateFlow<Map<String, ProjectSnapshot>?> = snapshots

    init {
        scope.launch(ioDispatcher) { snapshots.value = store.readAll() }
    }

    fun retainTargets(
        listingKeys: Set<String>,
        gatewayAgents: Map<String, Set<String>>,
    ) {
        snapshots.value.orEmpty().forEach { (key, snapshot) ->
            val agents = gatewayAgents[key]
            when {
                agents != null -> {
                    val retained = snapshot.retainAgents(agents)
                    if (retained != snapshot) publish(key, retained)
                }

                key !in listingKeys -> {
                    forget(key)
                }
            }
        }
    }

    fun clearMissingGatewaySnapshot(gatewayId: String) {
        val previous = snapshots.value?.get(gatewayId)
        // Deletion suppression still applies if the gateway starts serving projects again.
        if (previous != null &&
            (previous.hiddenRepos.isNotEmpty() || previous.suppressed.values.any { it.isNotEmpty() })
        ) {
            publish(gatewayId, previous.copy(agents = emptyMap(), checkouts = null))
        } else {
            forget(gatewayId)
        }
    }

    // Callers hold writes across their read-modify-publish operation.
    fun publish(
        key: String,
        snapshot: ProjectSnapshot,
    ) {
        store.write(key, snapshot)
        snapshots.update { it.orEmpty() + (key to snapshot) }
    }

    fun forget(key: String) {
        store.delete(key)
        snapshots.update { it?.minus(key) }
    }
}

private fun ProjectSnapshot.retainAgents(agents: Set<String>): ProjectSnapshot =
    copy(
        agents = this.agents.filterKeys { it in agents },
        suppressed = suppressed.filterKeys { it in agents },
        statuses = statuses.filterKeys { it in agents },
    )
