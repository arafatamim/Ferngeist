package com.tamimarafat.ferngeist.feature.serverlist.local

import android.app.PendingIntent
import com.tamimarafat.ferngeist.core.common.MviViewModel
import com.tamimarafat.ferngeist.core.model.GatewaySource
import com.tamimarafat.ferngeist.core.model.LOCAL_GATEWAY_ADMIN_PORT
import com.tamimarafat.ferngeist.core.model.LOCAL_GATEWAY_HOST
import com.tamimarafat.ferngeist.core.model.LOCAL_GATEWAY_PORT
import com.tamimarafat.ferngeist.core.model.isLocalGatewayHost
import com.tamimarafat.ferngeist.core.model.repository.GatewaySourceRepository
import com.tamimarafat.ferngeist.core.model.repository.resolveLocalId
import com.tamimarafat.ferngeist.feature.serverlist.defaultDeviceName
import com.tamimarafat.ferngeist.feature.serverlist.toEpochMillisOrNull
import com.tamimarafat.ferngeist.gateway.GatewayPairingResult
import com.tamimarafat.ferngeist.gateway.GatewayProtocolMismatchException
import com.tamimarafat.ferngeist.gateway.GatewayRepository
import com.tamimarafat.ferngeist.gateway.GatewayRequestException
import com.tamimarafat.ferngeist.gateway.porthole.GatewayInstallPart
import com.tamimarafat.ferngeist.gateway.porthole.LocalGatewayHost
import com.tamimarafat.ferngeist.gateway.porthole.LocalHostFailure
import com.tamimarafat.ferngeist.gateway.porthole.LocalHostResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

private const val LOCAL_SCHEME = "http"
private const val LOCAL_AUTHORITY = "$LOCAL_GATEWAY_HOST:$LOCAL_GATEWAY_PORT"
private const val LOCAL_ADMIN_AUTHORITY = "$LOCAL_GATEWAY_HOST:$LOCAL_GATEWAY_ADMIN_PORT"
private const val ADMIN_TOKEN_BYTES = 32
private val START_TIMEOUT = 60.seconds
private val START_POLL_INTERVAL = 1.seconds

data class LocalGatewayUiState(
    val phase: LocalGatewayPhase = LocalGatewayPhase.Checking,
    /** A gateway set up on this phone before; setting up again repairs that entry. */
    val existing: GatewaySource? = null,
    /** Porthole is not running [existing]: it was stopped there, or never came back. */
    val stopped: Boolean = false,
)

/** Whether to offer the saved gateway a start, or show how one is going; a failure stays until retried. */
val LocalGatewayUiState.offersStart: Boolean
    get() = existing != null && (stopped || phase is LocalGatewayPhase.Working || phase is LocalGatewayPhase.Failed)

/** Whether the saved gateway is running with nothing else going on, so it can be stopped. */
val LocalGatewayUiState.offersStop: Boolean
    get() = existing != null && !stopped && phase == LocalGatewayPhase.Ready

sealed interface LocalGatewayPhase {
    data object Checking : LocalGatewayPhase

    data object PortholeMissing : LocalGatewayPhase

    data object Ready : LocalGatewayPhase

    data class Working(
        val step: LocalGatewayStep,
        /** What [LocalGatewayStep.INSTALL] is busy with, once it has said so. */
        val part: GatewayInstallPart? = null,
    ) : LocalGatewayPhase

    data class Failed(
        val failure: LocalGatewayFailure,
        val detail: String? = null,
    ) : LocalGatewayPhase
}

enum class LocalGatewayStep { ACCESS, INSTALL, START }

enum class LocalGatewayFailure {
    ACCESS_REFUSED,
    PERMISSION_NEEDED,
    ACCESS_LOST,
    PORTHOLE_UNAVAILABLE,
    BUSY,
    INSTALL_FAILED,
    START_FAILED,
    APP_OUTDATED,
}

sealed interface LocalGatewayIntent {
    /** The screen came to the front, perhaps after the user installed Porthole or stopped the gateway. */
    data object Refresh : LocalGatewayIntent

    /** Starts the saved gateway again, without reinstalling or pairing. */
    data object Start : LocalGatewayIntent

    /** Stops the saved gateway and its agents until it is started again. */
    data object Stop : LocalGatewayIntent

    data class SetUp(
        val name: String,
    ) : LocalGatewayIntent

    /** The user came back from the screen [LocalGatewayEffect.AskUser] opened. */
    data object UserReturned : LocalGatewayIntent
}

sealed interface LocalGatewayEffect {
    data class AskUser(
        val intent: PendingIntent,
    ) : LocalGatewayEffect

    /** The saved gateway answers and accepts this device. */
    data class Connected(
        val gatewayId: String,
    ) : LocalGatewayEffect
}

/**
 * Sets up the gateway in Porthole on this phone and saves it like any paired gateway. Every step
 * can be repeated, so setting up again is also how a lost gateway is repaired. A stopped one only
 * needs starting.
 */
@HiltViewModel
class LocalGatewayViewModel
    @Inject
    constructor(
        private val host: LocalGatewayHost,
        private val gatewayRepository: GatewayRepository,
        private val gatewaySourceRepository: GatewaySourceRepository,
    ) : MviViewModel<LocalGatewayUiState, LocalGatewayIntent, LocalGatewayEffect>(LocalGatewayUiState()) {
        private var userReturn: CompletableDeferred<Unit>? = null

        override suspend fun handleIntent(intent: LocalGatewayIntent) {
            when (intent) {
                LocalGatewayIntent.Refresh -> {
                    refresh()
                }

                LocalGatewayIntent.UserReturned -> {
                    userReturn?.complete(Unit)
                }

                LocalGatewayIntent.Start -> {
                    state.value.existing?.let { work { start(it) } }
                }

                LocalGatewayIntent.Stop -> {
                    host.stopGateway()
                    // Asks Porthole again, so a stop that did not happen is not shown as one.
                    refresh()
                }

                is LocalGatewayIntent.SetUp -> {
                    work { setUp(intent.name) }
                }
            }
        }

        /** Runs one setup or start at a time; [action] returns why it stopped, or null once connected. */
        private suspend fun work(action: suspend () -> LocalGatewayPhase.Failed?) {
            if (state.value.phase is LocalGatewayPhase.Working) return
            val failed = action()
            updateState { copy(phase = failed ?: LocalGatewayPhase.Ready, stopped = stopped && failed != null) }
        }

        private suspend fun savedGateway(): GatewaySource? =
            gatewaySourceRepository.getGateways().first().firstOrNull { isLocalGatewayHost(it.host) }

        private suspend fun refresh() {
            val existing = savedGateway()
            val installed = host.isPortholeInstalled()
            // No answer says nothing about the gateway, so what was last known stands.
            val stopped = existing != null && host.isGatewayKept()?.not() ?: state.value.stopped
            updateState {
                val idle = phase !is LocalGatewayPhase.Working && phase !is LocalGatewayPhase.Failed
                copy(
                    existing = existing,
                    stopped = stopped,
                    phase =
                        when {
                            !idle -> phase
                            installed -> LocalGatewayPhase.Ready
                            else -> LocalGatewayPhase.PortholeMissing
                        },
                )
            }
        }

        private suspend fun start(existing: GatewaySource): LocalGatewayPhase.Failed? {
            val adminToken = newAdminToken()
            return perform(LocalGatewayStep.ACCESS) { host.requestAccess() }
                ?: perform(LocalGatewayStep.START) { host.startGateway(adminToken) }
                ?: onceAnswering {
                    gatewayRepository.listGatewaySessions(existing.scheme, existing.host, existing.gatewayCredential)
                    emitEffect(LocalGatewayEffect.Connected(existing.id))
                }
        }

        private suspend fun setUp(name: String): LocalGatewayPhase.Failed? {
            val refused = perform(LocalGatewayStep.ACCESS) { host.requestAccess() }
            val existing = state.value.existing
            return when {
                refused != null -> {
                    refused
                }

                // Restarting a gateway that still answers would end the chats running on it.
                existing != null && stillConnects(existing) -> {
                    emitEffect(LocalGatewayEffect.Connected(existing.id))
                    null
                }

                else -> {
                    installAndConnect(name, existing)
                }
            }
        }

        private suspend fun installAndConnect(
            name: String,
            existing: GatewaySource?,
        ): LocalGatewayPhase.Failed? {
            // Never stored: a later setup restarts the gateway with a new token instead.
            val adminToken = newAdminToken()
            return perform(LocalGatewayStep.INSTALL) { host.installGateway(::showInstalling) }
                ?: startAndConnect(adminToken, name, existing)
        }

        /** Without a saved entry the app offers no way to stop the gateway, so a first setup that ends early does. */
        private suspend fun startAndConnect(
            adminToken: String,
            name: String,
            existing: GatewaySource?,
        ): LocalGatewayPhase.Failed? =
            try {
                perform(LocalGatewayStep.START) { host.startGateway(adminToken) }
                    ?: connect(adminToken, name, existing)
            } finally {
                // Asks the store: leaving can cancel the save after it went through.
                withContext(NonCancellable) { if (savedGateway() == null) host.stopGateway() }
            }

        private fun showInstalling(part: GatewayInstallPart) =
            updateState { copy(phase = LocalGatewayPhase.Working(LocalGatewayStep.INSTALL, part)) }

        /** Runs [action], sending the user to Porthole at most once. Returns the failure, if any. */
        private suspend fun perform(
            step: LocalGatewayStep,
            action: suspend () -> LocalHostResult,
        ): LocalGatewayPhase.Failed? {
            updateState { copy(phase = LocalGatewayPhase.Working(step)) }
            var result = action()
            if (result is LocalHostResult.NeedsUser) {
                val returned = CompletableDeferred<Unit>().also { userReturn = it }
                emitEffect(LocalGatewayEffect.AskUser(result.intent))
                returned.await()
                // Not judged by how the user came back: Android settings report "canceled" even
                // after the user allowed it.
                result = action()
            }
            return when (result) {
                LocalHostResult.Done -> {
                    null
                }

                is LocalHostResult.NeedsUser -> {
                    LocalGatewayPhase.Failed(
                        if (step == LocalGatewayStep.ACCESS) {
                            LocalGatewayFailure.ACCESS_REFUSED
                        } else {
                            LocalGatewayFailure.PERMISSION_NEEDED
                        },
                    )
                }

                is LocalHostResult.Failed -> {
                    LocalGatewayPhase.Failed(result.reason.during(step), result.detail)
                }
            }
        }

        private suspend fun stillConnects(gateway: GatewaySource): Boolean =
            host.isGatewayKept() != false &&
                try {
                    gatewayRepository.fetchStatus(gateway.scheme, gateway.host)
                    gatewayRepository.listGatewaySessions(gateway.scheme, gateway.host, gateway.gatewayCredential)
                    true
                } catch (_: IOException) {
                    false
                } catch (_: GatewayRequestException) {
                    false
                } catch (_: GatewayProtocolMismatchException) {
                    false
                }

        private suspend fun connect(
            adminToken: String,
            name: String,
            existing: GatewaySource?,
        ): LocalGatewayPhase.Failed? =
            onceAnswering {
                val pairing =
                    gatewayRepository.provisionDevice(
                        scheme = LOCAL_SCHEME,
                        adminHost = LOCAL_ADMIN_AUTHORITY,
                        adminToken = adminToken,
                        deviceName = defaultDeviceName(),
                    )
                emitEffect(LocalGatewayEffect.Connected(save(pairing, name, existing)))
            }

        /** Waits for the gateway just started, then runs [use]; a refusal from either is a failed start. */
        private suspend fun onceAnswering(use: suspend () -> Unit): LocalGatewayPhase.Failed? =
            try {
                awaitGateway()
                use()
                null
            } catch (_: GatewayProtocolMismatchException) {
                // Setup installs the newest gateway, so the app is the old side.
                LocalGatewayPhase.Failed(LocalGatewayFailure.APP_OUTDATED)
            } catch (error: IOException) {
                LocalGatewayPhase.Failed(LocalGatewayFailure.START_FAILED, error.message)
            } catch (error: GatewayRequestException) {
                LocalGatewayPhase.Failed(LocalGatewayFailure.START_FAILED, error.message)
            }

        private suspend fun awaitGateway() {
            var lastError: IOException? = null
            withTimeoutOrNull(START_TIMEOUT) {
                while (true) {
                    try {
                        return@withTimeoutOrNull gatewayRepository.fetchStatus(LOCAL_SCHEME, LOCAL_AUTHORITY)
                    } catch (error: IOException) {
                        // Refused until the new process listens.
                        lastError = error
                        delay(START_POLL_INTERVAL)
                    }
                }
            } ?: throw lastError ?: IOException("The gateway did not answer.")
        }

        private suspend fun save(
            pairing: GatewayPairingResult,
            name: String,
            existing: GatewaySource?,
        ): String {
            // One workspace, one entry: a recreated workspace has a new gatewayId but the same row.
            val savedId = pairing.gatewayId?.let { gatewaySourceRepository.resolveLocalId(it) } ?: existing?.id
            val gateway =
                GatewaySource(
                    id = savedId ?: UUID.randomUUID().toString(),
                    name = existing?.name ?: name.trim(),
                    scheme = LOCAL_SCHEME,
                    host = LOCAL_AUTHORITY,
                    gatewayCredential = pairing.gatewayCredential,
                    gatewayCredentialExpiresAt = pairing.expiresAt.toEpochMillisOrNull(),
                    gatewayId = pairing.gatewayId,
                )
            // Adding replaces the row, which deletes its agents along with it.
            if (savedId == null) {
                gatewaySourceRepository.addGateway(gateway)
            } else {
                gatewaySourceRepository.updateGateway(gateway)
            }
            // Known at once, so the screen does not offer a first setup again while it leaves.
            updateState { copy(existing = gateway) }
            return gateway.id
        }
    }

private fun newAdminToken(): String {
    val bytes = ByteArray(ADMIN_TOKEN_BYTES).also { SecureRandom().nextBytes(it) }
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}

private fun LocalHostFailure.during(step: LocalGatewayStep): LocalGatewayFailure =
    when (this) {
        LocalHostFailure.ACCESS_LOST -> {
            LocalGatewayFailure.ACCESS_LOST
        }

        LocalHostFailure.UNAVAILABLE -> {
            LocalGatewayFailure.PORTHOLE_UNAVAILABLE
        }

        LocalHostFailure.BUSY -> {
            LocalGatewayFailure.BUSY
        }

        LocalHostFailure.COMMAND_FAILED -> {
            if (step == LocalGatewayStep.START) {
                LocalGatewayFailure.START_FAILED
            } else {
                LocalGatewayFailure.INSTALL_FAILED
            }
        }
    }
