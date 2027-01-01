package com.tamimarafat.ferngeist.feature.sessionlist.project

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.core.common.ui.handCursor
import com.tamimarafat.ferngeist.core.common.ui.sheet.FerngeistModalBottomSheet
import com.tamimarafat.ferngeist.core.common.ui.status.AgentMark
import com.tamimarafat.ferngeist.core.model.LaunchableTarget
import com.tamimarafat.ferngeist.feature.sessionlist.R
import com.tamimarafat.ferngeist.gateway.projects.GatewayProjectLine
import kotlinx.coroutines.launch

/**
 * The agents a new chat can start with, in [agentsInSheetOrder]; the first is marked
 * "Last used here" when [firstLastUsed].
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AgentSheet(
    agents: List<LaunchableTarget.GatewayAgent>,
    firstLastUsed: Boolean,
    statuses: Map<String, GatewayProjectLine.Agent>,
    onDismiss: () -> Unit,
    onPick: (LaunchableTarget.GatewayAgent) -> Unit,
) {
    val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
    val coroutineScope = rememberCoroutineScope()
    FerngeistModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier =
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            SheetTitle(stringResource(R.string.sessionlist_project_pick_agent))
            // Slide the sheet away first; the chat then opens on a settled screen.
            AgentRows(agents, firstLastUsed, statuses) { agent ->
                coroutineScope.launch { sheetState.hide() }.invokeOnCompletion { onPick(agent) }
            }
        }
    }
}

@Composable
internal fun SheetTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        maxLines = 1,
        overflow = TextOverflow.MiddleEllipsis,
        modifier = Modifier.padding(start = 8.dp, bottom = 12.dp),
    )
}

/**
 * One segmented group of [agents]; an agent its gateway cannot launch stays listed, disabled.
 * [showGateway] names each agent's computer, for when they are not all on the same one.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AgentRows(
    agents: List<LaunchableTarget.GatewayAgent>,
    firstLastUsed: Boolean,
    statuses: Map<String, GatewayProjectLine.Agent>,
    enabled: Boolean = true,
    showGateway: Boolean = false,
    onPick: (LaunchableTarget.GatewayAgent) -> Unit,
) {
    agents.forEachIndexed { index, agent ->
        SegmentedListItem(
            onClick = { onPick(agent) },
            enabled = enabled && statuses[agent.id]?.launchAvailable != false,
            shapes = ListItemDefaults.segmentedShapes(index, agents.size),
            modifier = Modifier.handCursor(),
            leadingContent = { AgentMark(agent, size = 32.dp, active = false) },
            supportingContent = {
                val status = statuses[agent.id]
                val reason =
                    when (status?.status) {
                        "unsupported" -> {
                            stringResource(R.string.sessionlist_agent_listing_unsupported)
                        }

                        "authRequired" -> {
                            stringResource(R.string.sessionlist_agent_auth_required)
                        }

                        "failed" -> {
                            status.error ?: stringResource(R.string.sessionlist_agent_listing_failed)
                        }

                        else -> {
                            if (index == 0 &&
                                firstLastUsed
                            ) {
                                stringResource(R.string.sessionlist_project_last_used)
                            } else {
                                null
                            }
                        }
                    }
                val gateway = agent.gatewaySource.name.takeIf { showGateway }
                listOfNotNull(gateway, reason)
                    .takeIf { it.isNotEmpty() }
                    ?.let { Text(it.joinToString(" · ")) }
            },
        ) {
            Text(agent.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
