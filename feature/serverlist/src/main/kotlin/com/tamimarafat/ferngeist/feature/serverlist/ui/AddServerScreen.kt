package com.tamimarafat.ferngeist.feature.serverlist.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.core.common.ui.formContentMaxWidth
import com.tamimarafat.ferngeist.core.common.ui.handCursor
import com.tamimarafat.ferngeist.core.common.ui.loading.LoadingIndicator
import com.tamimarafat.ferngeist.feature.serverlist.AddServerEvent
import com.tamimarafat.ferngeist.feature.serverlist.AddServerViewModel
import com.tamimarafat.ferngeist.feature.serverlist.R

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AddServerScreen(
    onNavigateBack: () -> Unit,
    viewModel: AddServerViewModel,
    modifier: Modifier = Modifier,
) {
    val name by viewModel.name.collectAsState()
    val scheme by viewModel.scheme.collectAsState()
    val host by viewModel.host.collectAsState()
    val preferredAuthMethodId by viewModel.preferredAuthMethodId.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val isEditMode = viewModel.isEditMode

    val snackbarHostState = remember { SnackbarHostState() }
    val currentOnNavigateBack by rememberUpdatedState(onNavigateBack)

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is AddServerEvent.ServerSaved -> currentOnNavigateBack()
                is AddServerEvent.ShowError -> snackbarHostState.showSnackbar(event.message)
            }
        }
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            AddServerTopAppBar(
                isEditMode = isEditMode,
                onNavigateBack = onNavigateBack,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        AddServerContent(
            padding = padding,
            name = name,
            onUpdateName = viewModel::updateName,
            scheme = scheme,
            onSelectScheme = viewModel::updateScheme,
            host = host,
            onUpdateHost = viewModel::updateHost,
            preferredAuthMethodId = preferredAuthMethodId,
            isEditMode = isEditMode,
            clearPreferredAuthMethod = viewModel::clearPreferredAuthMethod,
            isLoading = isLoading,
            onSave = viewModel::saveServer,
        )
    }
}

@Composable
private fun AddServerContent(
    padding: PaddingValues,
    name: String,
    onUpdateName: (String) -> Unit,
    scheme: String,
    onSelectScheme: (String) -> Unit,
    host: String,
    onUpdateHost: (String) -> Unit,
    preferredAuthMethodId: String?,
    isEditMode: Boolean,
    clearPreferredAuthMethod: () -> Unit,
    isLoading: Boolean,
    onSave: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize().padding(padding),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier =
                Modifier
                    .formContentMaxWidth()
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Spacer(modifier = Modifier.height(4.dp))

            ServerDetailsSection(
                name = name,
                onUpdateName = onUpdateName,
                scheme = scheme,
                onSelectScheme = onSelectScheme,
                host = host,
                onUpdateHost = onUpdateHost,
            )

            ServerAuthSection(
                preferredAuthMethodId = preferredAuthMethodId,
                isEditMode = isEditMode,
                clearPreferredAuthMethod = clearPreferredAuthMethod,
            )

            Spacer(modifier = Modifier.height(4.dp))

            SaveServerButton(
                isLoading = isLoading,
                isEditMode = isEditMode,
                onSave = onSave,
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AddServerTopAppBar(
    isEditMode: Boolean,
    onNavigateBack: () -> Unit,
) {
    TopAppBar(
        title = {
            Text(
                text =
                    stringResource(
                        if (isEditMode) {
                            R.string.serverlist_add_server_title_edit
                        } else {
                            R.string.serverlist_add_server_title_new
                        },
                    ),
                style = MaterialTheme.typography.titleLargeEmphasized,
            )
        },
        navigationIcon = {
            FilledTonalIconButton(onClick = onNavigateBack, modifier = Modifier.handCursor()) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.serverlist_back_desc),
                )
            }
        },
        colors =
            TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
            ),
    )
}

@Composable
private fun ServerDetailsSection(
    name: String,
    onUpdateName: (String) -> Unit,
    scheme: String,
    onSelectScheme: (String) -> Unit,
    host: String,
    onUpdateHost: (String) -> Unit,
) {
    SectionCard(
        title = stringResource(R.string.serverlist_add_server_details_title),
        icon = Icons.Default.Dns,
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = onUpdateName,
            label = { Text(stringResource(R.string.serverlist_add_server_name_label)) },
            placeholder = { Text(stringResource(R.string.serverlist_add_server_name_placeholder)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = sectionTextFieldColors(),
        )

        ProtocolSection(scheme = scheme, onSelectScheme = onSelectScheme)

        Spacer(modifier = Modifier.height(16.dp))

        OutlinedTextField(
            value = host,
            onValueChange = onUpdateHost,
            label = { Text(stringResource(R.string.serverlist_add_server_host_label)) },
            placeholder = { Text(stringResource(R.string.serverlist_add_server_host_placeholder)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            shape = RoundedCornerShape(14.dp),
            colors = sectionTextFieldColors(),
        )

        if (host.isLoopbackHost()) {
            Spacer(modifier = Modifier.height(10.dp))
            WarningSurface(stringResource(R.string.serverlist_add_server_host_hint))
        }

        StdioHintCard()
    }
}

@Composable
private fun ColumnScope.ProtocolSection(
    scheme: String,
    onSelectScheme: (String) -> Unit,
) {
    Spacer(modifier = Modifier.height(16.dp))

    Text(
        text = stringResource(R.string.serverlist_add_server_protocol_label),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(8.dp))
    ProtocolSelector(
        selected = scheme,
        onSelect = onSelectScheme,
    )
    if (scheme == "ws") {
        Spacer(modifier = Modifier.height(10.dp))
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(R.string.serverlist_add_server_ws_warning),
                modifier = Modifier.padding(12.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StdioHintCard() {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.serverlist_add_server_stdio_hint),
                style = MaterialTheme.typography.bodyMediumEmphasized,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.serverlist_add_server_stdio_example),
                    modifier = Modifier.padding(10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                text = stringResource(R.string.serverlist_add_server_docs_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ColumnScope.ServerAuthSection(
    preferredAuthMethodId: String?,
    isEditMode: Boolean,
    clearPreferredAuthMethod: () -> Unit,
) {
    SectionCard(
        title = stringResource(R.string.serverlist_add_server_auth_title),
        subtitle = stringResource(R.string.serverlist_add_server_auth_subtitle),
        icon = Icons.Default.Key,
    ) {
        Text(
            text = stringResource(R.string.serverlist_add_server_auth_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        preferredAuthMethodId?.takeIf { it.isNotBlank() }?.let { methodId ->
            Spacer(modifier = Modifier.height(12.dp))
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.serverlist_add_server_stored_auth),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = methodId,
                        style = MaterialTheme.typography.bodyMediumEmphasized,
                    )
                    if (isEditMode) {
                        OutlinedButton(onClick = clearPreferredAuthMethod, modifier = Modifier.handCursor()) {
                            Text(stringResource(R.string.serverlist_add_server_clear_auth))
                        }
                    }
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(4.dp))
}

@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun SaveServerButton(
    isLoading: Boolean,
    isEditMode: Boolean,
    onSave: () -> Unit,
) {
    Button(
        onClick = onSave,
        modifier = Modifier.widthIn(min = 240.dp).height(56.dp).handCursor(enabled = !isLoading),
        enabled = !isLoading,
        shape = RoundedCornerShape(16.dp),
        colors =
            ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
    ) {
        if (isLoading) {
            LoadingIndicator(
                modifier = Modifier.size(22.dp),
                color = MaterialTheme.colorScheme.onPrimary,
            )
            Spacer(modifier = Modifier.width(10.dp))
        }
        Icon(
            Icons.Default.Save,
            contentDescription =
                if (isEditMode) {
                    stringResource(R.string.serverlist_add_server_btn_update)
                } else {
                    stringResource(R.string.serverlist_add_server_btn_add)
                },
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text =
                stringResource(
                    if (isEditMode) {
                        R.string.serverlist_add_server_btn_update
                    } else {
                        R.string.serverlist_add_server_btn_add
                    },
                ),
            style = MaterialTheme.typography.labelLargeEmphasized,
        )
    }
}

@Composable
internal fun WarningSurface(message: String) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = message,
            modifier = Modifier.padding(12.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

@Composable
internal fun ProtocolSelector(
    selected: String,
    onSelect: (String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ProtocolOption(
            label = stringResource(R.string.serverlist_add_server_ws),
            code = "ws",
            isSelected = selected == "ws",
            onClick = { onSelect("ws") },
            modifier = Modifier.weight(1f),
        )
        ProtocolOption(
            label = stringResource(R.string.serverlist_add_server_wss),
            code = "wss",
            isSelected = selected == "wss",
            onClick = { onSelect("wss") },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ProtocolOption(
    label: String,
    code: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor =
        if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        }
    val contentColor =
        if (isSelected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    val borderColor =
        if (isSelected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
        } else {
            MaterialTheme.colorScheme.outlineVariant
        }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier.height(52.dp).handCursor(),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (code == "wss") {
                Icon(
                    Icons.Default.Lock,
                    contentDescription = stringResource(R.string.serverlist_add_server_wss),
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = label,
                    style =
                        if (isSelected) {
                            MaterialTheme.typography.labelLargeEmphasized
                        } else {
                            MaterialTheme.typography.labelLarge
                        },
                )
                Text(
                    text = code,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor.copy(alpha = 0.7f),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SectionCard(
    title: String,
    icon: ImageVector,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
                    .animateContentSize(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(36.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = title,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmallEmphasized,
                    )
                    if (subtitle != null) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(16.dp))
            content()
        }
    }
}

@Composable
internal fun sectionTextFieldColors() =
    OutlinedTextFieldDefaults.colors(
        focusedBorderColor = MaterialTheme.colorScheme.primary,
        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
        focusedContainerColor = MaterialTheme.colorScheme.surface,
        unfocusedContainerColor = MaterialTheme.colorScheme.surface,
    )

private fun String.isLoopbackHost(): Boolean {
    val normalized = trim().lowercase()
    return normalized.startsWith("localhost") || normalized.startsWith("127.0.0.1")
}
