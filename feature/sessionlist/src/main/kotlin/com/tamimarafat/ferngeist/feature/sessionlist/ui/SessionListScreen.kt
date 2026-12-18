package com.tamimarafat.ferngeist.feature.sessionlist.ui

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingToolbarDefaults.floatingToolbarVerticalNestedScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.lerp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.agentclientprotocol.annotations.UnstableApi
import com.tamimarafat.ferngeist.core.common.ui.ServerSharedBoundsKey
import com.tamimarafat.ferngeist.core.common.ui.refresh.PullToRefreshLoadingIndicator
import com.tamimarafat.ferngeist.core.git.ui.FileMarkdownRenderer
import com.tamimarafat.ferngeist.core.git.ui.ProjectGitAction
import com.tamimarafat.ferngeist.core.model.LaunchableTarget
import com.tamimarafat.ferngeist.core.model.isSameCwd
import com.tamimarafat.ferngeist.core.model.projectName
import com.tamimarafat.ferngeist.feature.sessionlist.SessionListViewModel
import com.tamimarafat.ferngeist.feature.sessionlist.cwd.WorktreeScope
import com.tamimarafat.ferngeist.feature.sessionlist.cwd.path
import com.tamimarafat.ferngeist.feature.sessionlist.cwd.projectRoot
import com.tamimarafat.ferngeist.feature.sessionlist.git.scopedGitTarget
import com.tamimarafat.ferngeist.feature.sessionlist.ui.filters.ActiveFilterChips
import com.tamimarafat.ferngeist.feature.sessionlist.ui.filters.ProjectFilter
import kotlinx.coroutines.delay

/**
 * Full-screen session list for an ACP agent server.
 *
 * Shows sessions grouped by date ("Today", "Yesterday", formatted date, "Unknown").
 * Supports pull-to-refresh (when the agent advertises session listing capability),
 * a scroll-responsive title (lerps between headlineMedium and titleLarge),
 * and a FAB to create new sessions.
 *
 * Three content states: loading spinner → empty state → grouped session cards.
 */
private const val SESSION_LIST_POLL_MS = 30_000L

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalSharedTransitionApi::class,
    UnstableApi::class,
)
@Composable
fun SessionListScreen(
    navArgName: String?,
    loadedName: String?,
    serverId: String,
    onNavigateBack: () -> Unit,
    onNavigateToChat: (String, String, Long?, String?) -> Unit,
    viewModel: SessionListViewModel,
    sharedTransitionScope: SharedTransitionScope,
    animatedContentScope: AnimatedContentScope,
    markdownRenderer: FileMarkdownRenderer,
    openCreateSessionDialogOnLaunch: Boolean = false,
    showBackButton: Boolean = true,
    sharedBoundsEnabled: Boolean = true,
) {
    val state = rememberSessionListState(viewModel, navArgName, loadedName)
    val currentCwd = state.project.currentCwd
    val server by viewModel.server.collectAsState()
    val gitTarget =
        scopedGitTarget((server as? LaunchableTarget.GatewayAgent)?.gatewaySource, currentCwd, state.repoScope.scope)

    // The gateway has no change feed, so sessions created or advanced elsewhere (another
    // device, the CLI) only arrive by re-listing: on every resume, then on a slow poll while
    // the list is on screen and a chat holds a warm transport. The cache still paints first,
    // and a background listing is silent.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, viewModel) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.onAppear()
            // The server list's launch just listed; the first pass after it must not launch again.
            viewModel.refreshSessions(reuseRecent = true)
            while (true) {
                viewModel.refreshWorktrees()
                delay(SESSION_LIST_POLL_MS)
                viewModel.pollSessions()
            }
        }
    }

    SessionListEventEffects(
        viewModel = viewModel,
        state = state,
        pendingAuthentication = state.connection.pendingAuthentication,
        snackbarHostState = state.screen.snackbarHostState,
        selectedAuthMethodId = state.connection.selectedAuthMethodId,
        hasConsumedLaunchCreate = state.screen.hasConsumedLaunchCreate,
        openCreateSessionDialogOnLaunch = openCreateSessionDialogOnLaunch,
        onNavigateToChat = onNavigateToChat,
    )

    SessionListOverlays(
        showCwdDialog = state.project.showCwdDialog.value,
        recentCwds = state.project.recentCwds,
        sessions = state.rows.sessions,
        cwdRootOf =
            remember(currentCwd, state.repoScope.scopeOptions, state.worktree.worktrees) {
                { cwd: String ->
                    projectRoot(cwd, state.worktree.worktrees.orEmpty())
                }
            },
        cwdDialogValue = state.project.cwdDialogValue.value,
        currentCwd = currentCwd,
        onCwdDialogValueChange = { state.project.cwdDialogValue.value = it },
        onDismissCwdDialog = { state.project.showCwdDialog.value = false },
        onCancelCwdDialog = viewModel::cancelPendingCreateAfterCwd,
        updateCurrentCwd = { viewModel.updateCurrentCwd(it) },
        removeRecentCwd = viewModel::removeRecentCwd,
        showWorktreeSheet = state.worktree.showWorktreeSheet.value,
        scopeOptions = state.repoScope.scopeOptions,
        initialBase =
            (state.repoScope.scope as? WorktreeScope.Worktree)
                ?.let { picked ->
                    state.repoScope.scopeOptions
                        .firstOrNull { isSameCwd(it.path, picked.path) }
                        ?.worktree
                        ?.branch
                }.orEmpty(),
        loadRefs = viewModel::repoRefs,
        worktreeError = state.worktree.worktreeError,
        creatingWorktree = state.worktree.creatingWorktree,
        onWorktreeFormChange = viewModel::clearWorktreeError,
        onDismissWorktreeSheet = {
            state.worktree.showWorktreeSheet.value = false
            viewModel.clearWorktreeError()
        },
        onCreateWorktreeSession = viewModel::createSessionInNewWorktree,
        pendingWorktreeRemoval = state.worktree.pendingWorktreeRemoval.value,
        onDismissWorktreeRemoval = { state.worktree.pendingWorktreeRemoval.value = null },
        onConfirmWorktreeRemoval = { pending ->
            state.worktree.pendingWorktreeRemoval.value = null
            viewModel.removeWorktree(pending)
        },
        showConnectionStatusDialog = state.connection.showConnectionStatusDialog.value,
        connectionState = state.connection.connectionState,
        connectionDiagnostics = state.connection.connectionDiagnostics,
        fetchQuota = androidx.compose.runtime.remember(viewModel) { viewModel::fetchProviderQuotas },
        onDismissConnectionStatusDialog = { state.connection.showConnectionStatusDialog.value = false },
        pendingAuthentication = state.connection.pendingAuthentication,
        selectedAuthMethodId = state.connection.selectedAuthMethodId.value,
        isAuthenticating = viewModel.isLoading.collectAsState().value,
        installProgress = viewModel.agentInstallProgress.collectAsState(initial = null).value,
        onSelectedAuthMethodChange = { state.connection.selectedAuthMethodId.value = it },
        onSubmit = { methodId, values -> viewModel.authenticate(methodId, values) },
        onReconnect = viewModel::reconnectPendingAuthentication,
        onDismissAuthentication = viewModel::dismissAuthenticationPrompt,
    )

    SessionListScaffold(
        state = state,
        serverId = serverId,
        currentCwd = currentCwd,
        gitAction = { ProjectGitAction(gitTarget, viewModel.gitReaderFactory, markdownRenderer) },
        onShowCwdDialog = {
            state.project.cwdDialogValue.value = currentCwd.orEmpty()
            state.project.showCwdDialog.value = true
        },
        onShowCwdForNewChat = {
            state.project.cwdDialogValue.value = currentCwd.orEmpty()
            viewModel.setPendingCreateAfterCwd()
            state.project.showCwdDialog.value = true
        },
        onSelectRepo = viewModel::updateCurrentCwd,
        onShowConnectionStatusDialog = { state.connection.showConnectionStatusDialog.value = true },
        showBackButton = showBackButton,
        sharedBoundsEnabled = sharedBoundsEnabled,
        onNavigateBack = onNavigateBack,
        onNavigateToChat = onNavigateToChat,
        onRemoveWorktree = viewModel::requestRemoveWorktree,
        onCloseSession = viewModel::closeSession,
        onDeleteSession = viewModel::deleteSession,
        createSession = {
            if (currentCwd.isNullOrBlank()) {
                state.project.cwdDialogValue.value = currentCwd.orEmpty()
                viewModel.setPendingCreateAfterCwd()
                state.project.showCwdDialog.value = true
            } else {
                viewModel.createSessionInScope()
            }
        },
        createWorktreeSession = {
            viewModel.clearWorktreeError()
            state.worktree.showWorktreeSheet.value = true
        },
        onSelectScope = viewModel::selectScope,
        onRefresh = { viewModel.refreshSessions(isUserInitiated = true) },
        onChatOpen = viewModel::onChatOpened,
        sharedTransitionScope = sharedTransitionScope,
        animatedContentScope = animatedContentScope,
    )
}

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalSharedTransitionApi::class,
)
@Composable
private fun SessionListScaffold(
    state: SessionListState,
    serverId: String,
    currentCwd: String?,
    gitAction: @Composable () -> Unit,
    showBackButton: Boolean,
    sharedBoundsEnabled: Boolean,
    onShowCwdDialog: () -> Unit,
    onShowCwdForNewChat: () -> Unit,
    onSelectRepo: (String) -> Unit,
    onShowConnectionStatusDialog: () -> Unit,
    onNavigateBack: () -> Unit,
    onNavigateToChat: (String, String, Long?, String?) -> Unit,
    onRemoveWorktree: (sessionId: String?, worktreeId: String) -> Unit,
    onCloseSession: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    createSession: () -> Unit,
    createWorktreeSession: () -> Unit,
    onSelectScope: (WorktreeScope) -> Unit,
    onRefresh: () -> Unit,
    onChatOpen: () -> Unit,
    sharedTransitionScope: SharedTransitionScope,
    animatedContentScope: AnimatedContentScope,
) {
    val collapse =
        state.screen.scrollBehavior.state.collapsedFraction
            .coerceIn(0f, 1f)
    // Interpolate title size between expanded (headlineMedium) and collapsed (titleLarge)
    // as the user scrolls — gives a smooth visual transition in the top bar.
    val titleStyle =
        lerp(
            MaterialTheme.typography.headlineMediumEmphasized, // expanded
            MaterialTheme.typography.titleLarge, // collapsed
            collapse,
        )
    var showFilters by rememberSaveable { mutableStateOf(false) }
    var choosingChatLocation by rememberSaveable { mutableStateOf(false) }
    val scope = state.repoScope.scope
    val scopeName = scopeChipLabel(scope, state.repoScope.scopeOptions)
    val projectFilter =
        currentCwd
            ?.takeIf { it.isNotBlank() }
            ?.let { name -> ProjectFilter(projectName(name)) { onSelectRepo("") } }
    val filterCount =
        (if (projectFilter == null) 0 else 1) +
            (if (scope == WorktreeScope.All) 0 else 1)

    // The whole list grows out of the agent card it was opened from. Not in the workspace: the
    // card stays on screen beside this pane, and two live claimants scale to each other's bounds.
    val transitionModifier =
        if (sharedBoundsEnabled) {
            with(sharedTransitionScope) {
                Modifier.sharedBounds(
                    sharedContentState = rememberSharedContentState(key = ServerSharedBoundsKey(serverId)),
                    animatedVisibilityScope = animatedContentScope,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(),
                )
            }
        } else {
            Modifier
        }

    Box(
        modifier =
            transitionModifier
                .sessionListContainer(state, onRefresh)
                .floatingToolbarVerticalNestedScroll(
                    expanded = state.repoScope.toolbarExpanded.value,
                    onExpand = { state.repoScope.toolbarExpanded.value = true },
                    onCollapse = { state.repoScope.toolbarExpanded.value = false },
                ).background(MaterialTheme.colorScheme.surface),
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            topBar = {
                SessionListTopBar(
                    state = state,
                    serverId = serverId,
                    titleStyle = titleStyle,
                    gitAction = gitAction,
                    onShowConnectionStatusDialog = onShowConnectionStatusDialog,
                    showBackButton = showBackButton,
                    sharedBoundsEnabled = sharedBoundsEnabled,
                    onNavigateBack = onNavigateBack,
                    sharedTransitionScope = sharedTransitionScope,
                    animatedContentScope = animatedContentScope,
                    filterChips = {
                        ActiveFilterChips(
                            agentName = null,
                            agentIconUrl = null,
                            scopeName = scopeName,
                            project = projectFilter,
                            onEdit = {
                                choosingChatLocation = false
                                showFilters = true
                            },
                            onClearAgent = {},
                            onClearScope = { onSelectScope(WorktreeScope.All) },
                        )
                    },
                )
            },
            floatingActionButton = {
                WorktreeToolbar(
                    expanded = state.repoScope.toolbarExpanded.value,
                    worktreesEnabled = state.repoScope.scopeEnabled,
                    scope = scope,
                    options = state.repoScope.scopeOptions,
                    onNewChat = {
                        choosingChatLocation = true
                        showFilters = true
                    },
                    filterButton = {
                        FiltersButton(
                            expanded = state.repoScope.toolbarExpanded.value,
                            count = filterCount,
                            onClick = {
                                choosingChatLocation = false
                                showFilters = true
                            },
                        )
                    },
                )
            },
            snackbarHost = { SnackbarHost(state.screen.snackbarHostState) },
        ) { padding ->
            SessionListContent(
                padding = padding,
                state = state,
                onNavigateToChat = onNavigateToChat,
                onRemoveWorktree = onRemoveWorktree,
                onCloseSession = onCloseSession,
                onDeleteSession = onDeleteSession,
                createSession = {
                    choosingChatLocation = true
                    showFilters = true
                },
                onChatOpen = onChatOpen,
                sharedTransitionScope = sharedTransitionScope,
                animatedContentScope = animatedContentScope,
                sharedBoundsEnabled = sharedBoundsEnabled,
            )
        }

        if (showFilters) {
            AgentFiltersSheet(
                repo = currentCwd,
                projects = state.project.projects,
                worktreesEnabled = state.repoScope.scopeEnabled,
                scope = state.repoScope.scope,
                options = state.repoScope.scopeOptions,
                onDismiss = { showFilters = false },
                onSelectProject = onSelectRepo,
                onOtherProject = chooseCwdAction(choosingChatLocation, onShowCwdForNewChat, onShowCwdDialog),
                onSelectScope = onSelectScope,
                onNewWorktree = createWorktreeSession,
                onRemoveWorktree = { onRemoveWorktree(null, it) },
                onStartChat = createSession.takeIf { choosingChatLocation },
            )
        }

        SessionListRefreshIndicator(state)
    }
}

private fun chooseCwdAction(
    choosingChatLocation: Boolean,
    onShowCwdForNewChat: () -> Unit,
    onShowCwdDialog: () -> Unit,
): () -> Unit = if (choosingChatLocation) onShowCwdForNewChat else onShowCwdDialog

@OptIn(ExperimentalMaterial3Api::class)
private fun Modifier.sessionListContainer(
    state: SessionListState,
    onRefresh: () -> Unit,
): Modifier =
    if (state.rows.supportsSessionList) {
        this
            .fillMaxSize()
            .nestedScroll(state.screen.scrollBehavior.nestedScrollConnection)
            .pullToRefresh(
                state = state.screen.pullToRefreshState,
                isRefreshing = state.screen.isRefreshing,
                onRefresh = onRefresh,
            )
    } else {
        this
            .fillMaxSize()
            .nestedScroll(state.screen.scrollBehavior.nestedScrollConnection)
    }

@Composable
private fun BoxScope.SessionListRefreshIndicator(state: SessionListState) {
    if (state.rows.supportsSessionList) {
        PullToRefreshLoadingIndicator(
            state = state.screen.pullToRefreshState,
            isRefreshing = state.screen.isRefreshing,
            modifier =
                Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding(),
        )
    }
}
