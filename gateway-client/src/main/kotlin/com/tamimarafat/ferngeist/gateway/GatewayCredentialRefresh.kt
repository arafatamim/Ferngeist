package com.tamimarafat.ferngeist.gateway

import android.util.Log
import com.tamimarafat.ferngeist.core.model.GatewaySource
import com.tamimarafat.ferngeist.core.model.isLocalGatewayHost
import com.tamimarafat.ferngeist.core.model.repository.GatewaySourceRepository
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.time.Instant

private const val GATEWAY_REFRESH_WINDOW_MS = 24L * 60L * 60L * 1000L
private const val TAG = "GatewayCredentialRefresh"

suspend fun refreshGatewaySourceIfNeeded(
    gatewaySource: GatewaySource,
    gatewayRepository: GatewayRepository,
    gatewaySourceRepository: GatewaySourceRepository,
    nowMillis: Long = System.currentTimeMillis(),
): GatewaySource {
    val expiresAt = gatewaySource.gatewayCredentialExpiresAt
    if (expiresAt == null || expiresAt - nowMillis > GATEWAY_REFRESH_WINDOW_MS) {
        return gatewaySource
    }
    val refreshed =
        refreshGatewayCredential(gatewaySource, gatewayRepository)
            ?: return gatewaySource
    val updated =
        gatewaySource.copy(
            gatewayCredential = refreshed.gatewayCredential,
            gatewayCredentialExpiresAt = refreshed.expiresAt.toEpochMillisOrNull(),
            gatewayId = refreshed.gatewayId ?: gatewaySource.gatewayId,
        )
    gatewaySourceRepository.updateGateway(updated)
    return updated
}

/**
 * Removes a gateway that answered [GatewayCredentialExpiredException], so the user pairs it again.
 * The gateway on this phone stays: setting it up again repairs the entry, while removing it would
 * delete its agents and leave it running with nothing in the app to stop it.
 */
suspend fun GatewaySourceRepository.forgetRefusedGateway(id: String) {
    val runsHere = getGateway(id)?.let { isLocalGatewayHost(it.host) } == true
    if (!runsHere) deleteGateway(id)
}

/**
 * Attempts to refresh the gateway credential.
 * Returns null on non-fatal failures (gateway rejected the refresh, network error)
 * so the caller can fall back to the existing credential.
 * [GatewayCredentialExpiredException] and [CancellationException] are rethrown —
 * the former requires caller intervention (re-pair), the latter must not be swallowed.
 */
private suspend fun refreshGatewayCredential(
    gatewaySource: GatewaySource,
    gatewayRepository: GatewayRepository,
): GatewayPairingResult? =
    try {
        gatewayRepository.refreshCredential(
            scheme = gatewaySource.scheme,
            host = gatewaySource.host,
            gatewayCredential = gatewaySource.gatewayCredential,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: GatewayCredentialExpiredException) {
        throw e
    } catch (e: GatewayRequestException) {
        // Non-fatal: the gateway rejected the refresh (HTTP error, transient failure).
        // Fall back to the existing credential rather than blocking the caller.
        val _ =
            runCatching {
                Log.w(TAG, "refresh rejected for ${gatewaySource.name}, keeping existing credential: ${e.message}")
            }
        null
    } catch (e: IOException) {
        // Non-fatal: network error during credential refresh.
        // Fall back to the existing credential.
        val _ =
            runCatching {
                Log.w(TAG, "network error refreshing ${gatewaySource.name}, keeping existing credential: ${e.message}")
            }
        null
    } catch (_: SerializationException) {
        // A malformed response cannot replace the credential we already have.
        val _ =
            runCatching {
                Log.w(
                    TAG,
                    "invalid refresh response for ${gatewaySource.name}, keeping existing credential",
                )
            }
        null
    }

private fun String.toEpochMillisOrNull(): Long? = runCatching { Instant.parse(this).toEpochMilli() }.getOrNull()
