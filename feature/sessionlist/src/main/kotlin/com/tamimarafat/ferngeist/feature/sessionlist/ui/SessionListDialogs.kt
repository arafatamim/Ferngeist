package com.tamimarafat.ferngeist.feature.sessionlist.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.key
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpAuthState
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpAuthStatus
import com.tamimarafat.ferngeist.core.common.ui.auth.AuthenticationDialog
import com.tamimarafat.ferngeist.core.common.ui.diagnostics.ConnectionDiagnosticsSheet
import com.tamimarafat.ferngeist.core.model.AgentInstallProgress
import com.tamimarafat.ferngeist.core.model.ChatConnectionDiagnostics
import com.tamimarafat.ferngeist.core.model.ChatConnectionState
import com.tamimarafat.ferngeist.core.model.SessionSummary
import com.tamimarafat.ferngeist.core.model.auth.AuthenticationEnvVar
import com.tamimarafat.ferngeist.core.model.auth.AuthenticationMethod
import com.tamimarafat.ferngeist.core.model.auth.AuthenticationRequest
import com.tamimarafat.ferngeist.feature.sessionlist.R
import com.tamimarafat.ferngeist.feature.sessionlist.SessionListEvent
import com.tamimarafat.ferngeist.feature.sessionlist.SessionListPendingAuthentication
import com.tamimarafat.ferngeist.feature.sessionlist.cwd.ScopeOption
import com.tamimarafat.ferngeist.gateway.GatewayGitRefs

@Composable
internal fun SessionListOverlays(
    showCwdDialog: Boolean,
    recentCwds: List<String>,
    sessions: List<SessionSummary>,
    cwdRootOf: (String) -> String,
    cwdDialogValue: String,
    currentCwd: String?,
    onCwdDialogValueChange: (String) -> Unit,
    onDismissCwdDialog: () -> Unit,
    onCancelCwdDialog: () -> Unit,
    updateCurrentCwd: (String) -> Unit,
    removeRecentCwd: (String) -> Unit,
    showWorktreeSheet: Boolean,
    scopeOptions: List<ScopeOption>,
    initialBase: String,
    loadRefs: suspend (String) -> GatewayGitRefs,
    worktreeError: String?,
    creatingWorktree: Boolean,
    onWorktreeFormChange: () -> Unit,
    onDismissWorktreeSheet: () -> Unit,
    onCreateWorktreeSession: (repo: String, base: String?, branch: String?) -> Unit,
    pendingWorktreeRemoval: SessionListEvent.ConfirmRemoveWorktree?,
    onDismissWorktreeRemoval: () -> Unit,
    onConfirmWorktreeRemoval: (SessionListEvent.ConfirmRemoveWorktree) -> Unit,
    showConnectionStatusDialog: Boolean,
    connectionState: ChatConnectionState,
    connectionDiagnostics: ChatConnectionDiagnostics,
    authStatus: AcpAuthStatus?,
    fetchQuota: suspend () -> List<com.tamimarafat.ferngeist.core.model.AgentQuota>?,
    onDismissConnectionStatusDialog: () -> Unit,
    pendingAuthentication: SessionListPendingAuthentication?,
    isAuthenticating: Boolean,
    installProgress: AgentInstallProgress?,
    selectedAuthMethodId: String?,
    onSelectedAuthMethodChange: (String) -> Unit,
    onSubmit: (String, Map<String, String>) -> Unit,
    onReconnect: () -> Unit,
    onDismissAuthentication: () -> Unit,
) {
    if (showCwdDialog) {
        SessionCwdDialog(
            recentCwds = recentCwds,
            sessions = sessions,
            rootOf = cwdRootOf,
            cwdDialogValue = cwdDialogValue,
            currentCwd = currentCwd,
            onCwdDialogValueChange = onCwdDialogValueChange,
            onDismiss = onDismissCwdDialog,
            onCancel = onCancelCwdDialog,
            updateCurrentCwd = updateCurrentCwd,
            removeRecentCwd = removeRecentCwd,
        )
    }

    if (showWorktreeSheet) {
        NewWorktreeSheet(
            repo = currentCwd.orEmpty(),
            branches = scopeOptions.map { it.worktree.branch },
            initialBase = initialBase,
            error = worktreeError,
            creating = creatingWorktree,
            onFormChange = onWorktreeFormChange,
            onCreate = onCreateWorktreeSession,
            loadRefs = loadRefs,
            onDismiss = onDismissWorktreeSheet,
        )
    }

    pendingWorktreeRemoval?.let { pending ->
        RemoveWorktreeDialog(
            pending = pending,
            onDismiss = onDismissWorktreeRemoval,
            onConfirm = onConfirmWorktreeRemoval,
        )
    }

    if (showConnectionStatusDialog) {
        SessionConnectionStatusDialog(
            connectionState = connectionState,
            diagnostics = connectionDiagnostics,
            authStatus = authStatus,
            fetchQuota = fetchQuota,
            onDismiss = onDismissConnectionStatusDialog,
        )
    }

    pendingAuthentication?.let { pending ->
        PendingAuthenticationDialog(
            pendingAuthentication = pending,
            isAuthenticating = isAuthenticating,
            installProgress = installProgress,
            selectedAuthMethodId = selectedAuthMethodId,
            onSelectedAuthMethodChange = onSelectedAuthMethodChange,
            onSubmit = onSubmit,
            onReconnect = onReconnect,
            onDismiss = onDismissAuthentication,
        )
    }
}

@Composable
private fun SessionCwdDialog(
    recentCwds: List<String>,
    sessions: List<SessionSummary>,
    rootOf: (String) -> String,
    cwdDialogValue: String,
    currentCwd: String?,
    onCwdDialogValueChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onCancel: () -> Unit,
    updateCurrentCwd: (String) -> Unit,
    removeRecentCwd: (String) -> Unit,
) {
    CwdDialog(
        recentCwds = recentCwds,
        sessions = sessions,
        cwdDialogValue = cwdDialogValue,
        onCwdDialogValueChange = onCwdDialogValueChange,
        onSave = {
            onDismiss()
            updateCurrentCwd(cwdDialogValue)
        },
        onClear =
            if (currentCwd != null) {
                {
                    onDismiss()
                    updateCurrentCwd("")
                }
            } else {
                null
            },
        onDismiss = {
            onCancel()
            onDismiss()
        },
        onRemoveRecentCwd = removeRecentCwd,
        rootOf = rootOf,
    )
}

@Composable
@NonRestartableComposable
private fun SessionConnectionStatusDialog(
    connectionState: ChatConnectionState,
    diagnostics: ChatConnectionDiagnostics,
    authStatus: AcpAuthStatus?,
    fetchQuota: suspend () -> List<com.tamimarafat.ferngeist.core.model.AgentQuota>?,
    onDismiss: () -> Unit,
) {
    ConnectionDiagnosticsSheet(
        connectionState = connectionState,
        diagnostics = diagnostics,
        fetchQuota = fetchQuota,
        onDismiss = onDismiss,
        headerContent = { SessionAuthStatus(authStatus) },
    )
}

@Composable
private fun SessionAuthStatus(status: AcpAuthStatus?) {
    if (status == null || status.state == AcpAuthState.UNKNOWN) return
    if (status.state == AcpAuthState.UNAUTHENTICATED) {
        Text(
            text = stringResource(R.string.sessionlist_auth_not_signed_in),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val active = status.accounts.filter { it.active == true }
    val accounts = active.ifEmpty { status.accounts }
    if (accounts.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        accounts.forEach { account ->
            Text(account.label, style = MaterialTheme.typography.bodyMedium)
            account.description?.takeIf { it.isNotBlank() }?.let { description ->
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PendingAuthenticationDialog(
    pendingAuthentication: SessionListPendingAuthentication,
    isAuthenticating: Boolean,
    installProgress: AgentInstallProgress?,
    selectedAuthMethodId: String?,
    onSelectedAuthMethodChange: (String) -> Unit,
    onSubmit: (String, Map<String, String>) -> Unit,
    onReconnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    key(pendingAuthentication.serverId, pendingAuthentication.pendingAction) {
        AuthenticationDialog(
            installProgress = installProgress,
            request =
                AuthenticationRequest(
                    agentName = pendingAuthentication.agentName,
                    methods =
                        pendingAuthentication.authMethods.map { method ->
                            AuthenticationMethod(
                                id = method.id,
                                name = method.name,
                                description = method.description,
                                type = method.type,
                                envVars =
                                    method.envVars.map {
                                        AuthenticationEnvVar(it.name, it.label, it.secret, it.optional)
                                    },
                                link = method.link,
                                args = method.args,
                            )
                        },
                    errorMessage = pendingAuthentication.authErrorMessage,
                    isAuthenticating = isAuthenticating,
                ),
            title = stringResource(R.string.sessionlist_auth_title, pendingAuthentication.serverName),
            gatewayBacked = pendingAuthentication.gatewayRuntimeId != null,
            selectedAuthMethodId = selectedAuthMethodId,
            onSelectedAuthMethodChange = onSelectedAuthMethodChange,
            initialEnvValues = pendingAuthentication.persistedEnvValues,
            onSubmit = onSubmit,
            onReconnect = onReconnect,
            onDismiss = onDismiss,
        )
    }
}
