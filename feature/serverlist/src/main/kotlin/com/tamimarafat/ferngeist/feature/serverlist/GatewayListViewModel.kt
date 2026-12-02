package com.tamimarafat.ferngeist.feature.serverlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tamimarafat.ferngeist.core.model.GatewaySource
import com.tamimarafat.ferngeist.core.model.repository.GatewaySourceRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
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
    ) : ViewModel() {
        val gateways: StateFlow<List<GatewaySource>> =
            gatewaySourceRepository
                .getGateways()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

        fun deleteGateway(gateway: GatewaySource) {
            viewModelScope.launch {
                gatewaySourceRepository.deleteGateway(gateway.id)
            }
        }
    }
