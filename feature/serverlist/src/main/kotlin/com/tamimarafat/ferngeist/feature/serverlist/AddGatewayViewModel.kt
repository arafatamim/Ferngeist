package com.tamimarafat.ferngeist.feature.serverlist

import android.app.Application
import android.os.Build
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.tamimarafat.ferngeist.core.model.GatewaySource
import com.tamimarafat.ferngeist.core.model.LOCAL_GATEWAY_HOST
import com.tamimarafat.ferngeist.core.model.repository.GatewaySourceRepository
import com.tamimarafat.ferngeist.core.model.repository.resolveLocalId
import com.tamimarafat.ferngeist.gateway.GatewayPairingPayload
import com.tamimarafat.ferngeist.gateway.GatewayPairingPayloadParser
import com.tamimarafat.ferngeist.gateway.GatewayRepository
import com.tamimarafat.ferngeist.gateway.GatewayStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AddGatewayUiState(
    val status: GatewayStatus? = null,
    val importedPairingPayload: GatewayPairingPayload? = null,
    val isCheckingStatus: Boolean = false,
    val isSaving: Boolean = false,
)

@HiltViewModel
class AddGatewayViewModel
    @Inject
    constructor(
        private val application: Application,
        private val gatewaySourceRepository: GatewaySourceRepository,
        private val gatewayRepository: GatewayRepository,
        savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        private val resources get() = application.resources
        private val initialServerId: String? = savedStateHandle.get<String>("serverId")
        private var existingGateway: GatewaySource? = null

        private val _name = MutableStateFlow("")
        val name: StateFlow<String> = _name.asStateFlow()

        private val _scheme = MutableStateFlow("http")
        val scheme: StateFlow<String> = _scheme.asStateFlow()

        private val _host = MutableStateFlow("")
        val host: StateFlow<String> = _host.asStateFlow()

        private val _deviceName = MutableStateFlow(defaultDeviceName())
        val deviceName: StateFlow<String> = _deviceName.asStateFlow()

        private val _pairingQrPayload = MutableStateFlow("")
        val pairingQrPayload: StateFlow<String> = _pairingQrPayload.asStateFlow()

        private val _pairingCode = MutableStateFlow("")
        val pairingCode: StateFlow<String> = _pairingCode.asStateFlow()

        private val _uiState = MutableStateFlow(AddGatewayUiState())
        val uiState: StateFlow<AddGatewayUiState> = _uiState.asStateFlow()

        private val _events = Channel<AddGatewayEvent>(Channel.BUFFERED)
        val events = _events.receiveAsFlow()

        val isEditMode: Boolean = initialServerId != null

        private var activeChallengeId: String? = null

        init {
            if (initialServerId != null) {
                loadExisting(initialServerId)
            }
        }

        fun updateName(value: String) {
            _name.value = value
        }

        fun updateScheme(value: String) {
            _scheme.value = value
            _uiState.value = _uiState.value.copy(status = null)
        }

        fun updateHost(value: String) {
            _host.value = value
            _uiState.value = _uiState.value.copy(status = null)
        }

        fun updateDeviceName(value: String) {
            _deviceName.value = value
        }

        fun updatePairingQrPayload(value: String) {
            _pairingQrPayload.value = value
        }

        fun applyPairingPayload() {
            val payload = GatewayPairingPayloadParser.parse(_pairingQrPayload.value)
            if (payload == null) {
                showMessage(resources.getString(R.string.serverlist_error_invalid_payload))
                return
            }
            _scheme.value = payload.scheme
            _host.value = payload.host
            _pairingCode.value = payload.code
            activeChallengeId = payload.challengeId
            _name.value = extractHostnameFromHost(payload.host)
            _uiState.value = _uiState.value.copy(importedPairingPayload = payload, status = null)
            checkStatus()
        }

        /** The entered or scanned host, or null after telling the user why it cannot be used. */
        private fun requestedHost(): String? {
            val host = _host.value.trim()
            val address = "${_scheme.value}://$host"
            val problem =
                when {
                    host.isBlank() -> {
                        "Gateway host is required"
                    }

                    // A pairing code must not reach into the user's Porthole workspace. Matched anywhere
                    // in the text, since a crafted scheme or "user@host" also leads there.
                    host != existingGateway?.host && address.contains(LOCAL_GATEWAY_HOST, ignoreCase = true) -> {
                        resources.getString(R.string.serverlist_error_reserved_host)
                    }

                    else -> {
                        return host
                    }
                }
            showMessage(problem)
            return null
        }

        fun checkStatus() {
            viewModelScope.launch {
                val gatewayHost = requestedHost() ?: return@launch
                _uiState.value = _uiState.value.copy(isCheckingStatus = true)
                runCatching {
                    gatewayRepository.fetchStatus(_scheme.value, gatewayHost)
                }.onSuccess { status ->
                    _uiState.value = _uiState.value.copy(status = status, isCheckingStatus = false)
                    _name.value = status.name
                }.onFailure { error ->
                    _uiState.value = _uiState.value.copy(isCheckingStatus = false)
                    showMessage("Could not reach gateway: ${error.message ?: "unknown error"}")
                }
            }
        }

        fun pairAndSaveWithCode(codeFromDialog: String) {
            viewModelScope.launch {
                val gatewayHost = requestedHost() ?: return@launch
                val gatewayName = _name.value.trim()
                if (gatewayName.isBlank()) {
                    showMessage("Name is required")
                    return@launch
                }
                val trimmedCode = codeFromDialog.trim()
                if (trimmedCode.isBlank()) {
                    showMessage("Pairing code is required")
                    return@launch
                }

                _uiState.value = _uiState.value.copy(isSaving = true)
                val challengeResult =
                    runCatching {
                        val pairingResponse = gatewayRepository.startPairing(_scheme.value, gatewayHost)
                        pairingResponse.challengeId
                    }
                if (challengeResult.isFailure) {
                    _uiState.value = _uiState.value.copy(isSaving = false)
                    showMessage(
                        "Could not start pairing: ${challengeResult.exceptionOrNull()?.message ?: "unknown error"}",
                    )
                    return@launch
                }
                val challengeId = challengeResult.getOrThrow()

                runCatching {
                    gatewayRepository.completePairing(
                        scheme = _scheme.value,
                        host = gatewayHost,
                        challengeId = challengeId,
                        code = trimmedCode,
                        deviceName = _deviceName.value.trim().ifBlank { defaultDeviceName() },
                    )
                }.onSuccess { pairing ->
                    savePairingResult(pairing, gatewayName, gatewayHost)
                }.onFailure { error ->
                    _uiState.value = _uiState.value.copy(isSaving = false)
                    showMessage("Could not complete pairing: ${error.message ?: "unknown error"}")
                }
            }
        }

        fun saveGateway() {
            viewModelScope.launch {
                val gatewayHost = requestedHost() ?: return@launch
                val gatewayName = _name.value.trim()
                if (gatewayName.isBlank()) {
                    showMessage("Name is required")
                    return@launch
                }

                if (isEditMode) {
                    saveExistingGateway(gatewayHost, gatewayName)
                    return@launch
                }

                val importedPayload = _uiState.value.importedPairingPayload
                val manualCode = _pairingCode.value.trim()
                val resolvedCode = importedPayload?.code ?: manualCode
                val challengeId =
                    resolvePairingChallenge(gatewayHost, importedPayload, manualCode) ?: return@launch

                if (resolvedCode.isBlank()) {
                    showMessage(resources.getString(R.string.serverlist_error_scan_or_paste))
                    return@launch
                }

                _uiState.value = _uiState.value.copy(isSaving = true)
                runCatching {
                    gatewayRepository.completePairing(
                        scheme = _scheme.value,
                        host = gatewayHost,
                        challengeId = challengeId,
                        code = resolvedCode,
                        deviceName = _deviceName.value.trim().ifBlank { defaultDeviceName() },
                    )
                }.onSuccess { pairing ->
                    savePairingResult(pairing, gatewayName, gatewayHost, preferredId = initialServerId)
                }.onFailure { error ->
                    _uiState.value = _uiState.value.copy(isSaving = false)
                    showMessage("Could not complete pairing: ${error.message ?: "unknown error"}")
                }
            }
        }

        private suspend fun saveExistingGateway(
            gatewayHost: String,
            gatewayName: String,
        ) {
            val currentGateway = existingGateway
            if (currentGateway == null) {
                showMessage("Gateway could not be loaded")
                return
            }
            _uiState.value = _uiState.value.copy(isSaving = true)
            runCatching {
                val updatedGateway =
                    currentGateway.copy(
                        name = gatewayName,
                        scheme = _scheme.value,
                        host = gatewayHost,
                        gatewayRemoteMode =
                            _uiState.value.status
                                ?.remote
                                ?.mode ?: currentGateway.gatewayRemoteMode,
                    )
                gatewaySourceRepository.updateGateway(updatedGateway)
                existingGateway = updatedGateway
            }.onSuccess {
                _uiState.value = _uiState.value.copy(isSaving = false)
                _events.send(AddGatewayEvent.GatewaySaved)
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(isSaving = false)
                showMessage("Could not save gateway: ${error.message ?: "unknown error"}")
            }
        }

        /**
         * Starts pairing when no challenge id is available yet. Returns the
         * challenge id, or null after surfacing the failure to stop the save.
         */
        private suspend fun resolvePairingChallenge(
            gatewayHost: String,
            importedPayload: com.tamimarafat.ferngeist.gateway.GatewayPairingPayload?,
            manualCode: String,
        ): String? {
            val existing = activeChallengeId ?: importedPayload?.challengeId
            if (!existing.isNullOrBlank() || manualCode.isBlank()) {
                return existing
            }
            _uiState.value = _uiState.value.copy(isCheckingStatus = true)
            val pairingResponse =
                runCatching {
                    gatewayRepository.startPairing(_scheme.value, gatewayHost)
                }.getOrElse { error ->
                    _uiState.value = _uiState.value.copy(isCheckingStatus = false)
                    showMessage("Could not start pairing: ${error.message ?: "unknown error"}")
                    return null
                }
            activeChallengeId = pairingResponse.challengeId
            _uiState.value = _uiState.value.copy(isCheckingStatus = false)
            return pairingResponse.challengeId
        }

        /**
         * Persists a completed pairing, reusing the existing local id for a known
         * gatewayId so chats/sessions opened under the old id stay attached, then
         * signals success.
         */
        private suspend fun savePairingResult(
            pairing: com.tamimarafat.ferngeist.gateway.GatewayPairingResult,
            gatewayName: String,
            gatewayHost: String,
            preferredId: String? = null,
        ) {
            // Re-pairing a known gateway must reuse its existing local id, not
            // mint a new UUID — otherwise chats/sessions opened under the old id
            // are orphaned and push deep-links/suppression stop matching.
            val existingId = pairing.gatewayId?.let { gatewaySourceRepository.resolveLocalId(it) }
            val gateway =
                GatewaySource(
                    id =
                        preferredId
                            ?: existingId
                            ?: java.util.UUID
                                .randomUUID()
                                .toString(),
                    name = gatewayName,
                    scheme = _scheme.value,
                    host = gatewayHost,
                    gatewayCredential = pairing.gatewayCredential,
                    gatewayCredentialExpiresAt = pairing.expiresAt.toEpochMillisOrNull(),
                    gatewayRemoteMode =
                        _uiState.value.status
                            ?.remote
                            ?.mode,
                    gatewayId = pairing.gatewayId,
                )
            gatewaySourceRepository.addGateway(gateway)
            _uiState.value = _uiState.value.copy(isSaving = false)
            _events.send(AddGatewayEvent.GatewaySaved)
        }

        private fun loadExisting(id: String) {
            viewModelScope.launch {
                val gateway = gatewaySourceRepository.getGateway(id)
                if (gateway != null) {
                    existingGateway = gateway
                    _name.value = gateway.name
                    _scheme.value = gateway.scheme
                    _host.value = gateway.host
                } else if (isEditMode) {
                    _events.send(
                        AddGatewayEvent.ShowError(
                            "Gateway could not be loaded. The credential may be corrupted. Please remove and re-pair.",
                        ),
                    )
                }
            }
        }

        fun showMessage(message: String) {
            _events.trySend(AddGatewayEvent.ShowError(message))
        }
    }

sealed interface AddGatewayEvent {
    data object GatewaySaved : AddGatewayEvent

    data class ShowError(
        val message: String,
    ) : AddGatewayEvent
}

private fun extractHostnameFromHost(host: String): String {
    val hostname = host.substringBefore(':')
    return hostname.ifBlank { "Gateway" }
}

internal fun defaultDeviceName(): String =
    listOfNotNull(Build.MANUFACTURER, Build.MODEL)
        .joinToString(" ")
        .trim()
        .ifBlank { "Ferngeist Android" }

internal fun String.toEpochMillisOrNull(): Long? =
    runCatching {
        java.time.Instant
            .parse(this)
            .toEpochMilli()
    }.getOrNull()
