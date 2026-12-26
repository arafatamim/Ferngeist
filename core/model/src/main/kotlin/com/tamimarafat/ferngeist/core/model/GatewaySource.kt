package com.tamimarafat.ferngeist.core.model

import java.util.UUID

/**
 * Host saved for the gateway in Ferngeist's Porthole workspace on this phone. `.invalid` never
 * resolves (RFC 6761), so only the Porthole transport can answer it.
 */
const val LOCAL_GATEWAY_HOST = "porthole.invalid"

/** Ports the gateway listens on inside the workspace; nothing on the phone listens on them. */
const val LOCAL_GATEWAY_PORT = 5788
const val LOCAL_GATEWAY_ADMIN_PORT = 5789

/** True when [authority] (`host[:port]`) is the gateway on this phone. */
fun isLocalGatewayHost(authority: String): Boolean = authority.substringBefore(':') == LOCAL_GATEWAY_HOST

/**
 * A paired gateway. Gateway-backed launch targets reference this
 * record instead of storing pairing credentials inside each target row.
 */
data class GatewaySource(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val scheme: String = "http",
    val host: String,
    val gatewayCredential: String,
    val gatewayCredentialExpiresAt: Long? = null,
    val gatewayRemoteMode: String? = null,
    // Gateway-owned identifier returned at pairing. Push payloads reference this as their
    // `serverId`; it's translated back to [id] for in-app deep-linking. Null for gateways
    // paired before the field existed (deep-links degrade to opening the app).
    val gatewayId: String? = null,
)
