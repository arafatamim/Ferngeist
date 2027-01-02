package com.tamimarafat.ferngeist.feature.serverlist.ui

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tamimarafat.ferngeist.acp.bridge.catalog.project.ProjectSummary
import com.tamimarafat.ferngeist.core.common.ui.ErrorStateCard
import com.tamimarafat.ferngeist.core.common.ui.install.AgentInstallStatus
import com.tamimarafat.ferngeist.core.model.AgentInstallProgress
import com.tamimarafat.ferngeist.core.model.LaunchableTarget
import com.tamimarafat.ferngeist.core.model.SessionSummary
import com.tamimarafat.ferngeist.core.model.TurnActivity
import com.tamimarafat.ferngeist.feature.serverlist.GatewayHealth
import com.tamimarafat.ferngeist.feature.serverlist.PendingAuthentication
import com.tamimarafat.ferngeist.feature.serverlist.PendingLaunchConsent
import com.tamimarafat.ferngeist.feature.serverlist.R
import com.tamimarafat.ferngeist.feature.serverlist.RecentSession
import com.tamimarafat.ferngeist.feature.serverlist.ServerListEvent
import com.tamimarafat.ferngeist.feature.serverlist.ServerListUiState
import com.tamimarafat.ferngeist.feature.serverlist.ServerListViewModel
import com.tamimarafat.ferngeist.feature.serverlist.ui.home.HomePagerMotion
import com.tamimarafat.ferngeist.feature.serverlist.ui.home.HomeTab
import com.tamimarafat.ferngeist.feature.serverlist.ui.home.HomeTabBar
import com.tamimarafat.ferngeist.feature.serverlist.ui.home.rememberHomePagerMotion
import com.tamimarafat.ferngeist.feature.serverlist.ui.projects.ProjectActions
import com.tamimarafat.ferngeist.gateway.projects.GatewayProjectLine
import com.tamimarafat.ferngeist.core.common.R as CommonR

/** Quick chat's sheet: projects, agents, their listing statuses, start (agent, cwd), dismiss. */
typealias QuickChatSheetSlot = @Composable (
    List<ProjectSummary>,
    List<LaunchableTarget.GatewayAgent>,
    Map<String, GatewayProjectLine.Agent>,
    (LaunchableTarget.GatewayAgent, String) -> Unit,
    () -> Unit,
) -> Unit

private data class ServerListScreenState(
    val servers: List<LaunchableTarget>,
    val gatewayCount: Int,
    val uiState: ServerListUiState,
    val isLoading: Boolean,
    val recentSessions: List<RecentSession>,
    val projects: List<ProjectSummary>,
    val hiddenProjects: List<ProjectSummary>,
    val snackbarHostState: SnackbarHostState,
    val pendingAuthentication: PendingAuthentication?,
    val pendingLaunchConsent: PendingLaunchConsent?,
    val liveServerIds: Set<String>,
    val connectedChatKeys: Set<String>,
    val agentActivities: Map<String, List<TurnActivity>>,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun rememberServerListState(viewModel: ServerListViewModel): ServerListScreenState {
    val servers by viewModel.servers.collectAsStateWithLifecycle()
    val gatewayCount by viewModel.gatewayCount.collectAsStateWithLifecycle()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isLoading by viewModel.isLoading.collectAsStateWithLifecycle()
    val recentSessions by viewModel.recentSessions.collectAsStateWithLifecycle()
    val liveServerIds by viewModel.liveServerIds.collectAsStateWithLifecycle()
    val connectedChatKeys by viewModel.connectedChatKeys.collectAsStateWithLifecycle()
    val projects by viewModel.projects.collectAsStateWithLifecycle()
    val hiddenProjects by viewModel.hiddenProjects.collectAsStateWithLifecycle()
    val agentActivities by viewModel.agentActivities.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    return ServerListScreenState(
        servers = servers.orEmpty(),
        gatewayCount = gatewayCount,
        uiState = uiState,
        isLoading = isLoading || servers == null,
        recentSessions = recentSessions,
        projects = projects,
        hiddenProjects = hiddenProjects,
        snackbarHostState = snackbarHostState,
        pendingAuthentication = uiState.pendingAuthentication,
        pendingLaunchConsent = uiState.pendingLaunchConsent,
        liveServerIds = liveServerIds,
        connectedChatKeys = connectedChatKeys,
        agentActivities = agentActivities,
    )
}

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalSharedTransitionApi::class,
)
@Composable
fun ServerListScreen(
    onNavigateToAddServer: () -> Unit,
    onNavigateToPairGateway: () -> Unit,
    onNavigateToGateways: () -> Unit,
    onNavigateToEditServer: (LaunchableTarget) -> Unit,
    onNavigateToSessions: (String, String, List<SessionSummary>, Boolean) -> Unit,
    onResumeSession: (RecentSession) -> Unit,
    onOpenProject: (ProjectSummary) -> Unit,
    // The project, worktree and agent sheets live with the project screen; the app hands them in.
    quickChatSheet: QuickChatSheetSlot,
    viewModel: ServerListViewModel,
    sharedTransitionScope: SharedTransitionScope,
    animatedContentScope: AnimatedContentScope,
    onHomeScreenReady: (Boolean) -> Unit = {},
) {
    val screenState = rememberServerListState(viewModel)
    val currentOnHomeScreenReady by rememberUpdatedState(onHomeScreenReady)
    DisposableEffect(viewModel) {
        onDispose {
            if (viewModel.uiState.value.connectingServerId != null) viewModel.disconnect()
        }
    }
    val servers = screenState.servers
    val gatewayCount = screenState.gatewayCount
    val installingAgents by viewModel.agentInstallations.collectAsStateWithLifecycle(emptyMap())
    val uiState = screenState.uiState.copy(installingAgents = installingAgents)
    val isLoading = screenState.isLoading
    val recentSessions = screenState.recentSessions
    val snackbarHostState = screenState.snackbarHostState
    var showAboutDialog by rememberSaveable { mutableStateOf(false) }
    var showQuickChat by rememberSaveable { mutableStateOf(false) }
    val refreshingGateways by viewModel.refreshing.collectAsStateWithLifecycle()
    val agentStatuses by viewModel.agentStatuses.collectAsStateWithLifecycle()
    val projectDiscoveryAllowed by viewModel.projectDiscoveryAllowed.collectAsStateWithLifecycle()
    val quickChatAvailable =
        screenState.projects.isNotEmpty() && servers.any { it is LaunchableTarget.GatewayAgent }

    // Hold the launch splash until the agent list has data and has drawn it. Waiting
    // a frame after the load flag clears means the frame the splash hands over to is
    // already the populated list, not a blank scaffold that fills in a beat later.
    // Entering home, including back from a chat, is a projects fetch trigger.
    SideEffect(projectDiscoveryAllowed) {
        if (projectDiscoveryAllowed) viewModel.refreshProjects()
    }

    LaunchedEffect(isLoading) {
        if (!isLoading) {
            withFrameNanos { }
            currentOnHomeScreenReady(true)
        }
    }

    ServerListDialogsAndEffects(
        viewModel = viewModel,
        snackbarHostState = snackbarHostState,
        uiState = uiState,
        showAboutDialog = showAboutDialog,
        onDismissAbout = { showAboutDialog = false },
        onNavigateToSessions = onNavigateToSessions,
        onQuickChat = onResumeSession,
    )

    ServerListScaffold(
        snackbarHostState = snackbarHostState,
        gatewayCount = gatewayCount,
        quickChatAvailable = quickChatAvailable,
        onAboutClick = { showAboutDialog = true },
        onQuickChat = { showQuickChat = true },
        refreshing = refreshingGateways.isNotEmpty(),
        onNavigateToGateways = onNavigateToGateways,
        onNavigateToPairGateway = onNavigateToPairGateway,
        onNavigateToAddServer = onNavigateToAddServer,
        isLoading = isLoading,
        servers = servers,
        recentSessions = recentSessions,
        projects = screenState.projects.filter { it.chats.isNotEmpty() },
        hiddenProjects = screenState.hiddenProjects.filter { it.chats.isNotEmpty() },
        projectActions =
            ProjectActions(
                onOpen = onOpenProject,
                onHide = { viewModel.setProjectHidden(it, true) },
                onShow = { viewModel.setProjectHidden(it, false) },
            ),
        uiState = uiState,
        liveServerIds = screenState.liveServerIds,
        gatewayHealthFlow = viewModel.gatewayHealth,
        connectedChatKeys = screenState.connectedChatKeys,
        agentActivities = screenState.agentActivities,
        onResumeSession = onResumeSession,
        onConnect = { viewModel.connectAndOpenServer(it) },
        onCancelLaunch = viewModel::disconnect,
        onEdit = onNavigateToEditServer,
        onDelete = { viewModel.deleteServer(it) },
        sharedTransitionScope = sharedTransitionScope,
        animatedContentScope = animatedContentScope,
    )
    if (showQuickChat && quickChatAvailable) {
        quickChatSheet(
            screenState.projects,
            servers.filterIsInstance<LaunchableTarget.GatewayAgent>(),
            agentStatuses,
            { target, cwd ->
                showQuickChat = false
                viewModel.startQuickChat(target, cwd)
            },
            { showQuickChat = false },
        )
    }
}

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalSharedTransitionApi::class,
)
@Composable
private fun ServerListScaffold(
    snackbarHostState: SnackbarHostState,
    onAboutClick: () -> Unit,
    onQuickChat: () -> Unit,
    gatewayCount: Int,
    quickChatAvailable: Boolean,
    onNavigateToGateways: () -> Unit,
    onNavigateToPairGateway: () -> Unit,
    onNavigateToAddServer: () -> Unit,
    isLoading: Boolean,
    servers: List<LaunchableTarget>,
    recentSessions: List<RecentSession>,
    projects: List<ProjectSummary>,
    hiddenProjects: List<ProjectSummary>,
    projectActions: ProjectActions,
    uiState: ServerListUiState,
    liveServerIds: Set<String>,
    gatewayHealthFlow: kotlinx.coroutines.flow.StateFlow<Map<String, GatewayHealth>>,
    connectedChatKeys: Set<String>,
    agentActivities: Map<String, List<TurnActivity>>,
    onResumeSession: (RecentSession) -> Unit,
    onConnect: (LaunchableTarget) -> Unit,
    onCancelLaunch: () -> Unit,
    onEdit: (LaunchableTarget) -> Unit,
    onDelete: (String) -> Unit,
    sharedTransitionScope: SharedTransitionScope,
    animatedContentScope: AnimatedContentScope,
    refreshing: Boolean = false,
) {
    // Hidden projects keep the page: it holds the only way to bring them back.
    val pager = rememberHomePagerMotion(hasProjects = projects.isNotEmpty() || hiddenProjects.isNotEmpty())
    val gatewayHealth = rememberGatewayHealth(gatewayHealthFlow, pager, isLoading, servers)
    val installProgress = uiState.connectingServerId?.let(uiState.installingAgents::get)
    if (pager.currentTab != HomeTab.AGENTS && uiState.pendingAuthentication == null && installProgress != null) {
        AlertDialog(
            onDismissRequest = onCancelLaunch,
            text = { AgentInstallStatus(installProgress) },
            confirmButton = {
                TextButton(onClick = onCancelLaunch) { Text(stringResource(CommonR.string.common_auth_cancel)) }
            },
        )
    }
    Scaffold(
        // Background surface; the lighter foreground sheet reads as elevated against it.
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        topBar = {
            ServerListTopBar(
                collapsed = recentSessions.isNotEmpty() && servers.size > 3,
                onAboutClick = onAboutClick,
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        val heroSession = recentSessions.firstOrNull()
        val olderSessions = if (recentSessions.size > 1) recentSessions.drop(1) else emptyList()

        Box(Modifier.padding(padding)) {
            ServerListContent(
                pager = pager,
                isLoading = isLoading,
                servers = servers,
                heroSession = heroSession,
                olderSessions = olderSessions,
                projects = projects,
                hiddenProjects = hiddenProjects,
                projectActions = projectActions,
                refreshing = refreshing,
                uiState = uiState,
                liveServerIds = liveServerIds,
                gatewayHealth = gatewayHealth,
                gatewayCount = gatewayCount,
                connectedChatKeys = connectedChatKeys,
                agentActivities = agentActivities,
                onResumeSession = onResumeSession,
                onConnect = onConnect,
                onEdit = onEdit,
                onDelete = onDelete,
                onPairGateway = onNavigateToPairGateway,
                sharedTransitionScope = sharedTransitionScope,
                animatedContentScope = animatedContentScope,
            )
            if (!isLoading) {
                HomeTabBar(
                    pager = pager,
                    quickChatAvailable = quickChatAvailable,
                    gatewayCount = gatewayCount,
                    onQuickChat = onQuickChat,
                    onGateways = if (gatewayCount > 0) onNavigateToGateways else onNavigateToPairGateway,
                    onAddAgent = onNavigateToAddServer,
                    modifier =
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = FloatingToolbarDefaults.ScreenOffset)
                            .offset(y = -FloatingToolbarDefaults.ScreenOffset),
                )
            }
        }
    }
}

@Composable
private fun rememberGatewayHealth(
    health: kotlinx.coroutines.flow.StateFlow<Map<String, GatewayHealth>>,
    pager: HomePagerMotion,
    isLoading: Boolean,
    servers: List<LaunchableTarget>,
): Map<String, GatewayHealth> =
    if (pager.currentTab == HomeTab.AGENTS && !isLoading && servers.isNotEmpty()) {
        health.collectAsStateWithLifecycle().value
    } else {
        emptyMap()
    }

@Composable
private fun ServerListDialogsAndEffects(
    viewModel: ServerListViewModel,
    snackbarHostState: SnackbarHostState,
    uiState: ServerListUiState,
    showAboutDialog: Boolean,
    onDismissAbout: () -> Unit,
    onNavigateToSessions: (String, String, List<SessionSummary>, Boolean) -> Unit,
    onQuickChat: (RecentSession) -> Unit,
) {
    val pendingAuthentication = uiState.pendingAuthentication
    val pendingLaunchConsent = uiState.pendingLaunchConsent
    var selectedAuthMethodId by rememberSaveable(pendingAuthentication?.serverId) {
        mutableStateOf(
            uiState.pendingAuthentication
                ?.authMethods
                ?.firstOrNull()
                ?.id,
        )
    }

    ServerListEventEffects(
        viewModel = viewModel,
        snackbarHostState = snackbarHostState,
        uiState = uiState,
        onNavigateToSessions = onNavigateToSessions,
        onQuickChat = onQuickChat,
    )

    ServerListDialogsHost(
        pendingAuthentication = pendingAuthentication,
        installProgress = pendingAuthentication?.let { uiState.installingAgents[it.serverId] },
        isAuthenticating =
            uiState.connectingServerId != null && uiState.connectingServerId == pendingAuthentication?.serverId,
        pendingLaunchConsent = pendingLaunchConsent,
        showAboutDialog = showAboutDialog,
        selectedAuthMethodId = selectedAuthMethodId,
        onSelectedAuthMethodChange = { methodId -> selectedAuthMethodId = methodId },
        onAuthenticate = { methodId, values ->
            pendingAuthentication?.let { viewModel.authenticate(it.serverId, methodId, values) }
        },
        onReconnect = { pendingAuthentication?.let { viewModel.retryPendingAuthentication(it.serverId) } },
        onDismissAuthentication = viewModel::dismissAuthenticationPrompt,
        onConfirmLaunchConsent = { viewModel.confirmLaunchConsent(it) },
        onDismissLaunchConsent = viewModel::dismissLaunchConsent,
        onDismissAbout = onDismissAbout,
    )
}

@Composable
private fun ServerListEventEffects(
    viewModel: ServerListViewModel,
    snackbarHostState: SnackbarHostState,
    uiState: ServerListUiState,
    onNavigateToSessions: (String, String, List<SessionSummary>, Boolean) -> Unit,
    onQuickChat: (RecentSession) -> Unit,
) {
    val currentOnNavigateToSessions by rememberUpdatedState(onNavigateToSessions)
    val currentOnQuickChat by rememberUpdatedState(onQuickChat)

    LaunchedEffect(Unit) {
        viewModel.events.collect { event ->
            when (event) {
                is ServerListEvent.NavigateToSessions -> {
                    currentOnNavigateToSessions(
                        event.serverId,
                        event.serverName,
                        event.sessions,
                        event.openCreateSessionDialog,
                    )
                }

                is ServerListEvent.StartChat -> {
                    currentOnQuickChat(event.session)
                }

                is ServerListEvent.ShowError -> {
                    snackbarHostState.showSnackbar(event.message)
                }
            }
        }
    }

    LaunchedEffect(uiState.showConnectionError) {
        uiState.showConnectionError?.let { error ->
            snackbarHostState.showSnackbar(error)
            viewModel.dismissError()
        }
    }
}

@Composable
private fun ServerListDialogsHost(
    pendingAuthentication: PendingAuthentication?,
    isAuthenticating: Boolean,
    installProgress: AgentInstallProgress?,
    pendingLaunchConsent: PendingLaunchConsent?,
    showAboutDialog: Boolean,
    selectedAuthMethodId: String?,
    onSelectedAuthMethodChange: (String) -> Unit,
    onAuthenticate: (String, Map<String, String>) -> Unit,
    onReconnect: () -> Unit,
    onDismissAuthentication: () -> Unit,
    onConfirmLaunchConsent: (String) -> Unit,
    onDismissLaunchConsent: () -> Unit,
    onDismissAbout: () -> Unit,
) {
    pendingAuthentication?.let {
        PendingAuthenticationDialog(
            pendingAuthentication = it,
            isAuthenticating = isAuthenticating,
            installProgress = installProgress,
            selectedAuthMethodId = selectedAuthMethodId,
            onSelectedAuthMethodChange = onSelectedAuthMethodChange,
            onSubmit = onAuthenticate,
            onReconnect = onReconnect,
            onDismiss = onDismissAuthentication,
        )
    }

    pendingLaunchConsent?.let { pending ->
        LaunchRiskConsentDialog(
            pending = pending,
            onConfirm = { onConfirmLaunchConsent(pending.serverId) },
            onDismiss = onDismissLaunchConsent,
        )
    }

    if (showAboutDialog) {
        AboutDialog(onDismiss = onDismissAbout)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ServerListContent(
    pager: HomePagerMotion,
    isLoading: Boolean,
    servers: List<LaunchableTarget>,
    heroSession: RecentSession?,
    olderSessions: List<RecentSession>,
    projects: List<ProjectSummary>,
    hiddenProjects: List<ProjectSummary>,
    projectActions: ProjectActions,
    uiState: ServerListUiState,
    liveServerIds: Set<String>,
    gatewayHealth: Map<String, GatewayHealth>,
    gatewayCount: Int,
    connectedChatKeys: Set<String>,
    agentActivities: Map<String, List<TurnActivity>>,
    onResumeSession: (RecentSession) -> Unit,
    onConnect: (LaunchableTarget) -> Unit,
    onEdit: (LaunchableTarget) -> Unit,
    onDelete: (String) -> Unit,
    onPairGateway: () -> Unit,
    sharedTransitionScope: SharedTransitionScope,
    animatedContentScope: AnimatedContentScope,
    modifier: Modifier = Modifier,
    refreshing: Boolean = false,
) {
    Box(
        modifier =
            modifier
                .fillMaxSize(),
    ) {
        when {
            // The splash covers the initial queries on a cold start, but not on a restore after
            // process death or behind a notification launch; stay blank rather than claim "empty".
            isLoading -> {}

            servers.isEmpty() -> {
                EmptyServerContent(
                    heroSession = heroSession,
                    olderSessions = olderSessions,
                    onResumeSession = onResumeSession,
                    onPairGateway = onPairGateway,
                    sharedTransitionScope = sharedTransitionScope,
                    animatedContentScope = animatedContentScope,
                )
            }

            else -> {
                AgentsBackdrop(
                    pager = pager,
                    heroSession = heroSession,
                    olderSessions = olderSessions,
                    servers = servers,
                    projects = projects,
                    hiddenProjects = hiddenProjects,
                    projectActions = projectActions,
                    refreshing = refreshing,
                    uiState = uiState,
                    liveServerIds = liveServerIds,
                    gatewayHealth = gatewayHealth,
                    gatewayCount = gatewayCount,
                    connectedChatKeys = connectedChatKeys,
                    agentActivities = agentActivities,
                    onResumeSession = onResumeSession,
                    onConnect = onConnect,
                    onEdit = onEdit,
                    onDelete = onDelete,
                    sharedTransitionScope = sharedTransitionScope,
                    animatedContentScope = animatedContentScope,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EmptyServerContent(
    heroSession: RecentSession?,
    olderSessions: List<RecentSession>,
    onResumeSession: (RecentSession) -> Unit,
    onPairGateway: () -> Unit,
    sharedTransitionScope: SharedTransitionScope,
    animatedContentScope: AnimatedContentScope,
) {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(modifier = Modifier.height(8.dp))
        heroSession?.let { hero ->
            ContinueSessionCard(
                session = hero,
                status = hero.activity,
                onClick = { onResumeSession(hero) },
                sharedTransitionScope = sharedTransitionScope,
                animatedContentScope = animatedContentScope,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        olderSessions.forEach { session ->
            RecentSessionCard(
                session = session,
                status = session.activity,
                onClick = { onResumeSession(session) },
                sharedTransitionScope = sharedTransitionScope,
                animatedContentScope = animatedContentScope,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        EmptyServerList(
            onPairGateway = onPairGateway,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Spacer(modifier = Modifier.height(96.dp))
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EmptyServerList(
    onPairGateway: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Lowest tone, like the agents sheet it stands in for: the scaffold behind is Low.
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        modifier = modifier.fillMaxWidth(),
    ) {
        // In the empty state, pairing a gateway is the hero action.
        ErrorStateCard(
            headline = stringResource(R.string.serverlist_empty_title),
            body = stringResource(R.string.serverlist_empty_body),
            icon = Icons.Default.SmartToy,
            medallionContainer = MaterialTheme.colorScheme.primaryContainer,
            medallionContent = MaterialTheme.colorScheme.onPrimaryContainer,
            medallionShape = MaterialShapes.Cookie9Sided.toShape(),
            ctaLabel = stringResource(R.string.serverlist_empty_action),
            onCta = onPairGateway,
            ctaIsHero = true,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 32.dp),
        )
    }
}
