package com.tamimarafat.ferngeist.gateway

import com.tamimarafat.ferngeist.core.model.GatewaySource
import com.tamimarafat.ferngeist.core.model.isLocalGatewayHost
import java.net.URI

/**
 * The WebSocket URL to attach to: the gateway's advertised URL, or — when it advertises
 * a host the device cannot route to (0.0.0.0, loopback) — the same URL with the gateway
 * source's host substituted in. The name of the gateway on this phone is replaced too: a remote
 * gateway must not pick a port inside the user's Porthole workspace.
 */
fun resolveGatewayWebSocketUrl(
    gatewaySource: GatewaySource,
    handoff: GatewayConnectResponse,
): String {
    val advertisedUrl = handoff.webSocketUrl.trim()
    val advertisedHost = runCatching { URI(advertisedUrl).host?.lowercase() }.getOrNull()
    val usable =
        advertisedHost != null && !isUnroutableGatewayHost(advertisedHost) && !isLocalGatewayHost(advertisedHost)
    if (usable) return advertisedUrl

    val socketScheme =
        when (gatewaySource.scheme.lowercase()) {
            "https", "wss" -> "wss"
            else -> "ws"
        }
    val advertised = runCatching { URI(advertisedUrl) }.getOrNull()
    val path = advertised?.rawPath.orEmpty()
    val query = advertised?.rawQuery?.let { "?$it" }.orEmpty()
    return "$socketScheme://${gatewaySource.host}$path$query"
}

fun isUnroutableGatewayHost(host: String): Boolean =
    host == "0.0.0.0" || host == "127.0.0.1" || host == "localhost" || host == "::1"
