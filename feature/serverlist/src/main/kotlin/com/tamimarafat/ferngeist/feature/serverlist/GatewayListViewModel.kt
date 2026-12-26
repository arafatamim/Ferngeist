package com.tamimarafat.ferngeist.feature.serverlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tamimarafat.ferngeist.core.model.GatewaySource
import com.tamimarafat.ferngeist.core.model.isLocalGatewayHost
import com.tamimarafat.ferngeist.core.model.repository.GatewaySourceRepository
import com.tamimarafat.ferngeist.gateway.porthole.LocalGatewayHost
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Lists paired gateways separately from launchable agents so the main
 * server list can stay focused on user-startable entries only.
 */
@HiltViewModel
class GatewayListViewModel
    @Inject
    constructor(
        private val gatewaySourceRepository: GatewaySourceRepository,
        private val localGatewayHost: LocalGatewayHost,
    ) : ViewModel() {
        val gateways: StateFlow<List<GatewaySource>> =
            gatewaySourceRepository
                .getGateways()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        private val _localStopFailures = Channel<Unit>(Channel.BUFFERED)

        /** The gateway on this phone could not be stopped, so its entry, the only way to stop it here, stays. */
        val localStopFailures = _localStopFailures.receiveAsFlow()

        fun deleteGateway(gateway: GatewaySource) {
            viewModelScope.launch {
                if (isLocalGatewayHost(gateway.host) && !localGatewayHost.stopGateway()) {
                    _localStopFailures.send(Unit)
                } else {
                    gatewaySourceRepository.deleteGateway(gateway.id)
                }
            }
        }
    }
