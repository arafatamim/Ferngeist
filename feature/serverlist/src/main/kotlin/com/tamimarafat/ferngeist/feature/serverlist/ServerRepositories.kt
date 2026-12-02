package com.tamimarafat.ferngeist.feature.serverlist

import com.tamimarafat.ferngeist.core.model.repository.GatewaySourceRepository
import com.tamimarafat.ferngeist.core.model.repository.LaunchableTargetRepository
import javax.inject.Inject

/**
 * The target and gateway registries used by the server list.
 */
data class ServerRepositories
    @Inject
    constructor(
        val launchableTargetRepository: LaunchableTargetRepository,
        val gatewaySourceRepository: GatewaySourceRepository,
    )
