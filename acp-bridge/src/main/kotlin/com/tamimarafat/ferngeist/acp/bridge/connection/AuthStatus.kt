package com.tamimarafat.ferngeist.acp.bridge.connection

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.model.AcpMethod
import com.agentclientprotocol.model.AuthAccount
import com.agentclientprotocol.model.AuthState
import com.agentclientprotocol.model.AuthStatusResponse
import com.agentclientprotocol.model.AuthStatusUpdateNotification
import com.agentclientprotocol.protocol.Protocol
import com.agentclientprotocol.protocol.setNotificationHandler

/** Authentication state the app shows and acts on; unrecognized wire states fold into [UNKNOWN]. */
enum class AcpAuthState {
    AUTHENTICATED,
    UNAUTHENTICATED,
    NOT_REQUIRED,
    UNKNOWN,
}

/** A configured account, kept to its display fields: never name, email or organization. */
data class AcpAuthAccount(
    val label: String,
    val description: String? = null,
    val active: Boolean? = null,
)

/** A complete auth status snapshot for one connection. */
data class AcpAuthStatus(
    val state: AcpAuthState,
    val accounts: List<AcpAuthAccount> = emptyList(),
)

/** Registers the agent's `auth/status_update` handler; call before `initialize`. */
@OptIn(UnstableApi::class)
internal fun Protocol.registerAuthStatusUpdates(onUpdate: (AcpAuthStatus) -> Unit) {
    setNotificationHandler(AcpMethod.ClientMethods.V1.AuthStatusUpdate) { params: AuthStatusUpdateNotification ->
        onUpdate(params.toAcpAuthStatus())
    }
}

internal fun AuthStatusResponse.toAcpAuthStatus(): AcpAuthStatus =
    AcpAuthStatus(
        state = state.toAcpAuthState(),
        accounts = accounts.map { it.toAcpAuthAccount() },
    )

internal fun AuthStatusUpdateNotification.toAcpAuthStatus(): AcpAuthStatus =
    AcpAuthStatus(
        state = state.toAcpAuthState(),
        accounts = accounts.map { it.toAcpAuthAccount() },
    )

private fun AuthState.toAcpAuthState(): AcpAuthState =
    when (this) {
        AuthState.Authenticated -> AcpAuthState.AUTHENTICATED
        AuthState.Unauthenticated -> AcpAuthState.UNAUTHENTICATED
        AuthState.NotRequired -> AcpAuthState.NOT_REQUIRED
        AuthState.Unknown, is AuthState.Other -> AcpAuthState.UNKNOWN
    }

private fun AuthAccount.toAcpAuthAccount(): AcpAuthAccount =
    AcpAuthAccount(
        label = label,
        description = description,
        active = active,
    )
