package com.tamimarafat.ferngeist.feature.sessionlist.project

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.acp.bridge.catalog.project.ProjectSummary
import com.tamimarafat.ferngeist.acp.bridge.catalog.project.projectRecencyOrder
import com.tamimarafat.ferngeist.core.common.ui.sheet.FerngeistModalBottomSheet
import com.tamimarafat.ferngeist.core.model.LaunchableTarget
import com.tamimarafat.ferngeist.core.model.isAbsoluteHostPath
import com.tamimarafat.ferngeist.core.model.isSameCwd
import com.tamimarafat.ferngeist.core.model.projectName
import com.tamimarafat.ferngeist.feature.sessionlist.R
import com.tamimarafat.ferngeist.feature.sessionlist.cwd.WorktreeScope
import com.tamimarafat.ferngeist.feature.sessionlist.cwd.branch
import com.tamimarafat.ferngeist.feature.sessionlist.cwd.path
import com.tamimarafat.ferngeist.feature.sessionlist.cwd.worktreeScopeOptions
import com.tamimarafat.ferngeist.feature.sessionlist.ui.ScopeRow
import com.tamimarafat.ferngeist.feature.sessionlist.ui.scopeSupportingText
import com.tamimarafat.ferngeist.gateway.projects.GatewayProjectLine
import kotlinx.coroutines.launch

private const val MAX_QUICK_CHAT_PROJECTS = 6

internal fun quickChatProjects(projects: List<ProjectSummary>): List<ProjectSummary> =
    projects.sortedWith(projectRecencyOrder).take(MAX_QUICK_CHAT_PROJECTS)

/**
 * The home's quick chat: the project sheet, the worktree sheet and the agent sheet stacked in one.
 * Picking a project or a checkout only moves the selection; picking an agent starts the chat there.
 * "Other project" takes a folder no chat has run in yet, and the agent picked says on which computer.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun QuickChatSheet(
    projects: List<ProjectSummary>,
    agents: List<LaunchableTarget.GatewayAgent>,
    statuses: Map<String, GatewayProjectLine.Agent>,
    onStart: (LaunchableTarget.GatewayAgent, cwd: String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sheetState =
        rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        )
    val coroutineScope = rememberCoroutineScope()
    val choices = remember(projects) { quickChatProjects(projects) }
    var projectKey by remember {
        mutableStateOf(choices.firstOrNull()?.let { it.gateway.id to it.repo })
    }
    // The typed folder while "Other project" is picked, else null.
    var otherFolder by rememberSaveable { mutableStateOf<String?>(null) }
    val project = choices.firstOrNull { (it.gateway.id to it.repo) == projectKey }.takeIf { otherFolder == null }
    var scope by remember(projectKey) { mutableStateOf<WorktreeScope>(WorktreeScope.Main) }
    // An agent can only start a chat on its own gateway's disk; a typed folder may be on any.
    val bound = if (otherFolder != null) agents else agents.filter { it.gatewaySource.id == project?.gateway?.id }
    val default = project?.let { defaultAgent(it.chats, scope, bound) }
    val cwd = otherFolder?.trim() ?: project?.let { (scope as? WorktreeScope.Worktree)?.path ?: it.repo }
    FerngeistModalBottomSheet(onDismissRequest = onDismiss, modifier = modifier, sheetState = sheetState) {
        Column(
            modifier =
                Modifier
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            SheetTitle(stringResource(R.string.sessionlist_scope_projects))
            ProjectChoices(
                projects = choices,
                selected = project,
                otherSelected = otherFolder != null,
                onSelect = {
                    otherFolder = null
                    projectKey = it.gateway.id to it.repo
                },
                onSelectOther = { if (otherFolder == null) otherFolder = "" },
            )
            otherFolder?.let { folder -> FolderField(folder) { otherFolder = it } }
            project?.takeIf { it.checkout != null }?.let { shown ->
                Spacer(Modifier.height(12.dp))
                SheetTitle(projectName(shown.repo))
                CheckoutChoices(shown, scope) { scope = it }
            }
            if (cwd != null) {
                Spacer(Modifier.height(12.dp))
                SheetTitle(stringResource(R.string.sessionlist_project_pick_agent))
                AgentRows(
                    agents = agentsInSheetOrder(default, bound),
                    firstLastUsed = default != null && project.chats.any { it.target.id == default.id },
                    statuses = statuses,
                    enabled = otherFolder == null || isAbsoluteHostPath(cwd),
                    showGateway = otherFolder != null && bound.distinctBy { it.gatewaySource.id }.size > 1,
                ) { agent ->
                    // Slide the sheet away first; the chat then opens on a settled screen.
                    coroutineScope.launch { sheetState.hide() }.invokeOnCompletion { onStart(agent, cwd) }
                }
            }
        }
    }
}

@Composable
private fun ProjectChoices(
    projects: List<ProjectSummary>,
    selected: ProjectSummary?,
    otherSelected: Boolean,
    onSelect: (ProjectSummary) -> Unit,
    onSelectOther: () -> Unit,
) {
    // The gateway tells two projects apart only when there is more than one.
    val showGateway = projects.distinctBy { it.gateway.id }.size > 1
    val count = projects.size + 1
    projects.forEachIndexed { index, project ->
        ScopeRow(
            selected = project == selected,
            label = projectName(project.repo),
            supporting = project.gateway.name.takeIf { showGateway },
            icon = Icons.Outlined.FolderOpen,
            shapes = ListItemDefaults.segmentedShapes(index, count),
            onClick = { onSelect(project) },
        )
    }
    ScopeRow(
        selected = otherSelected,
        label = stringResource(R.string.sessionlist_scope_other_project),
        supporting = null,
        icon = Icons.Outlined.Edit,
        shapes = ListItemDefaults.segmentedShapes(projects.size, count),
        onClick = onSelectOther,
    )
}

@Composable
private fun FolderField(
    folder: String,
    onFolderChange: (String) -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    OutlinedTextField(
        value = folder,
        onValueChange = onFolderChange,
        singleLine = true,
        label = { Text(stringResource(R.string.sessionlist_quick_chat_folder)) },
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).focusRequester(focus),
    )
}

@Composable
private fun CheckoutChoices(
    project: ProjectSummary,
    scope: WorktreeScope,
    onSelect: (WorktreeScope) -> Unit,
) {
    val options = worktreeScopeOptions(project.repo, project.worktrees(), project.chats.map { it.summary })
    val count = 1 + options.size
    ScopeRow(
        selected = scope == WorktreeScope.Main,
        label = stringResource(R.string.sessionlist_scope_main),
        supporting = null,
        icon = Icons.Outlined.FolderOpen,
        shapes = ListItemDefaults.segmentedShapes(0, count),
        onClick = { onSelect(WorktreeScope.Main) },
    )
    options.forEachIndexed { index, option ->
        ScopeRow(
            selected = scope is WorktreeScope.Worktree && isSameCwd(scope.path, option.path),
            label = option.branch,
            supporting = scopeSupportingText(option),
            icon = Icons.Outlined.AccountTree,
            shapes = ListItemDefaults.segmentedShapes(index + 1, count),
            onClick = { onSelect(WorktreeScope.Worktree(option.path)) },
            labelOverflow = TextOverflow.StartEllipsis,
        )
    }
}
