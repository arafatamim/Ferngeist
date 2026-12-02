package com.tamimarafat.ferngeist.cleanup

import com.tamimarafat.ferngeist.core.model.GatewaySource
import com.tamimarafat.ferngeist.core.model.LaunchableTarget
import com.tamimarafat.ferngeist.core.model.launchConsentKey
import com.tamimarafat.ferngeist.core.model.repository.GatewaySourceRepository
import com.tamimarafat.ferngeist.core.model.repository.LaunchableTargetRepository
import com.tamimarafat.ferngeist.core.model.store.TargetDataLock
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import javax.inject.Inject

internal class TargetRegistry
    @Inject
    constructor(
        private val targets: LaunchableTargetRepository,
        private val gateways: GatewaySourceRepository,
        private val dataLock: TargetDataLock,
    ) {
        // The Room-backed flows both emit before an empty registry can trigger cleanup.
        fun changes() =
            combine(targets.getTargets(), gateways.getGateways(), ::registeredTargets).distinctUntilChanged()

        suspend fun reconcile(cleanup: suspend (RegisteredTargets) -> Unit) {
            // A store must read its keep-set after entering the same lock as all of its writers.
            dataLock.withLock { cleanup(changes().first()) }
        }
    }

internal data class RegisteredTargets(
    val ids: Set<String>,
    val gatewayAgents: Map<String, Set<String>>,
    val consentKeys: Set<String>,
)

private fun registeredTargets(
    targets: List<LaunchableTarget>,
    gateways: List<GatewaySource>,
): RegisteredTargets {
    val bindings = targets.filterIsInstance<LaunchableTarget.GatewayAgent>().map { it.binding }
    val agentsByGateway = bindings.groupBy({ it.gatewaySourceId }, { it.agentId })
    val gatewayIds = gateways.mapTo(HashSet()) { it.id } + agentsByGateway.keys
    return RegisteredTargets(
        ids = targets.mapTo(HashSet()) { it.id },
        gatewayAgents = gatewayIds.associateWith { agentsByGateway[it].orEmpty().toSet() },
        consentKeys = bindings.mapTo(HashSet()) { it.launchConsentKey },
    )
}
