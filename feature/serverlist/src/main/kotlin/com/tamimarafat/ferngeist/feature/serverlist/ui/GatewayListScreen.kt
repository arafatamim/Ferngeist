package com.tamimarafat.ferngeist.feature.serverlist.ui

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.core.common.ui.handCursor
import com.tamimarafat.ferngeist.core.common.ui.onSecondaryClick
import com.tamimarafat.ferngeist.core.model.GatewaySource
import com.tamimarafat.ferngeist.core.model.isLocalGatewayHost
import com.tamimarafat.ferngeist.feature.serverlist.GatewayListViewModel
import com.tamimarafat.ferngeist.feature.serverlist.R

/**
 * Shows paired gateways only. Launchable gateway-backed agents are
 * managed from the gateway detail flow, not shown directly on this screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GatewayListScreen(
    onNavigateBack: () -> Unit,
    onPairAnother: () -> Unit,
    onEditGateway: (GatewaySource) -> Unit,
    onOpenGatewayAgents: (String) -> Unit,
    viewModel: GatewayListViewModel,
    modifier: Modifier = Modifier,
) {
    val gateways by viewModel.gateways.collectAsState()
    var pendingLocalDelete by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val stopFailedMessage by rememberUpdatedState(stringResource(R.string.serverlist_local_gateway_delete_failed))

    LaunchedEffect(viewModel) {
        viewModel.localStopFailures.collect { snackbarHostState.showSnackbar(stopFailedMessage) }
    }

    gateways.firstOrNull { it.id == pendingLocalDelete }?.let { gateway ->
        DeleteLocalGatewayDialog(
            onConfirm = {
                pendingLocalDelete = null
                viewModel.deleteGateway(gateway)
            },
            onDismiss = { pendingLocalDelete = null },
        )
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.serverlist_gateway_list_title)) },
                navigationIcon = {
                    FilledTonalIconButton(onClick = onNavigateBack, modifier = Modifier.handCursor()) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.serverlist_back_desc),
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            FloatingActionButton(onClick = onPairAnother, modifier = Modifier.handCursor()) {
                Icon(Icons.Default.Add, contentDescription = stringResource(R.string.serverlist_add_gateway_btn))
            }
        },
    ) { padding ->
        LazyColumn(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(gateways, key = { it.id }) { gateway ->
                Box(Modifier.animateItem()) {
                    GatewayCard(
                        gateway = gateway,
                        onOpenGatewayAgents = { onOpenGatewayAgents(gateway.id) },
                        onEditGateway = { onEditGateway(gateway) },
                        onDeleteGateway = {
                            if (isLocalGatewayHost(gateway.host)) {
                                pendingLocalDelete = gateway.id
                            } else {
                                viewModel.deleteGateway(gateway)
                            }
                        },
                    )
                }
            }
        }
    }
}

/** Unlike a remote gateway, this one stops running when it is removed. */
@Composable
private fun DeleteLocalGatewayDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.serverlist_local_gateway_delete_title)) },
        text = { Text(stringResource(R.string.serverlist_local_gateway_delete_body)) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.handCursor()) {
                Text(
                    stringResource(R.string.serverlist_gateway_list_delete),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.handCursor()) {
                Text(stringResource(R.string.serverlist_cancel))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun GatewayCard(
    gateway: GatewaySource,
    onOpenGatewayAgents: () -> Unit,
    onEditGateway: () -> Unit,
    onDeleteGateway: () -> Unit,
) {
    var showActionsMenu by rememberSaveable { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }

    Box(modifier = Modifier.fillMaxWidth()) {
        Card(
            shape = RoundedCornerShape(20.dp),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .handCursor()
                    .onSecondaryClick { showActionsMenu = true }
                    .combinedClickable(
                        onClick = onOpenGatewayAgents,
                        onLongClick = { showActionsMenu = true },
                    ).semantics {
                        contentDescription = gateway.name
                    },
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (isLocalGatewayHost(gateway.host)) Icons.Rounded.Smartphone else Icons.Rounded.Computer,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                GatewayCardText(gateway)
            }
        }

        GatewayActionsMenu(
            expanded = showActionsMenu,
            onDismiss = { showActionsMenu = false },
            interactionSource = interactionSource,
            onEdit = {
                showActionsMenu = false
                onEditGateway()
            },
            onDelete = {
                showActionsMenu = false
                onDeleteGateway()
            },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun GatewayCardText(gateway: GatewaySource) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(gateway.name, style = MaterialTheme.typography.titleMediumEmphasized)
        Text(
            text = gatewayAddressLabel(gateway),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        gateway.gatewayRemoteMode?.let {
            Text(
                text = stringResource(R.string.serverlist_gateway_list_remote_mode, gatewayRemoteModeLabel(it)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun GatewayActionsMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    interactionSource: MutableInteractionSource,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    DropdownMenuPopup(
        expanded = expanded,
        onDismissRequest = onDismiss,
    ) {
        DropdownMenuGroup(
            shapes = MenuDefaults.groupShape(0, 1),
            interactionSource = interactionSource,
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.serverlist_gateway_list_edit)) },
                modifier = Modifier.handCursor(),
                onClick = {
                    onDismiss()
                    onEdit()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.serverlist_gateway_list_delete)) },
                modifier = Modifier.handCursor(),
                onClick = {
                    onDismiss()
                    onDelete()
                },
            )
        }
    }
}
