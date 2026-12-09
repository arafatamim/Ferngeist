package com.tamimarafat.ferngeist.feature.sessionlist.project

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.acp.bridge.catalog.project.ProjectChat
import com.tamimarafat.ferngeist.core.common.ui.chat.ChatCardStamp
import com.tamimarafat.ferngeist.core.common.ui.chat.StatusCardBody
import com.tamimarafat.ferngeist.core.common.ui.status.AgentMark
import com.tamimarafat.ferngeist.core.common.ui.status.isActive
import com.tamimarafat.ferngeist.core.common.ui.typography.cardTitleWeight
import com.tamimarafat.ferngeist.core.common.ui.worktree.WorktreeBadge
import com.tamimarafat.ferngeist.core.model.TurnActivity
import com.tamimarafat.ferngeist.core.model.sessionTitleOrNull
import com.tamimarafat.ferngeist.feature.sessionlist.R
import com.tamimarafat.ferngeist.feature.sessionlist.ui.ChatCard
import com.tamimarafat.ferngeist.feature.sessionlist.ui.SessionActionsMenu
import com.tamimarafat.ferngeist.feature.sessionlist.ui.sessionCardTone
import com.tamimarafat.ferngeist.feature.sessionlist.ui.sessionSharedBounds
import com.tamimarafat.ferngeist.feature.sessionlist.ui.sessionTitleBounds
import com.tamimarafat.ferngeist.gateway.GatewayWorktree

/** One chat of a project: the agent list's chat card, led by the agent that owns it. */
@Composable
internal fun ProjectChatRow(
    chat: ProjectChat,
    worktree: GatewayWorktree?,
    worktreeBranch: String?,
    live: Boolean,
    status: TurnActivity,
    removing: Boolean,
    actions: ProjectChatActions,
    onClick: () -> Unit,
    sharedTransitionScope: SharedTransitionScope,
    animatedContentScope: AnimatedContentScope,
    sharedBoundsEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val menuInteractionSource = remember { MutableInteractionSource() }
    var showMenu by rememberSaveable(chat.target.id, chat.summary.id) { mutableStateOf(false) }
    // One tone drives both the card's ink and its agent mark, as on the agent and project cards.
    val tone = sessionCardTone(status.status, live)
    val hasMenu = !removing && listOfNotNull(actions.onClose, actions.onRemoveWorktree, actions.onDelete).isNotEmpty()
    val openMenu = {
        if (hasMenu) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            showMenu = true
        }
    }
    Box(modifier) {
        // The chat screen grows out of this card, as it does out of the agent list's.
        ChatCard(
            live = live,
            updatedAt = chat.summary.updatedAt,
            status = status,
            removing = removing,
            trailingStamp = false,
            onClick = onClick,
            onOpenMenu = openMenu,
            modifier =
                Modifier.sessionSharedBounds(
                    chat.summary.id,
                    sharedTransitionScope,
                    animatedContentScope,
                    sharedBoundsEnabled,
                ),
        ) {
            AgentMark(
                target = chat.target,
                size = 40.dp,
                active = status.status.isActive,
                status = status.status,
                tone = tone,
                modifier = Modifier.semantics { contentDescription = chat.target.name },
            )
            ProjectChatText(
                chat,
                status,
                live,
                worktree,
                worktreeBranch,
                Modifier.sessionTitleBounds(
                    chat.summary.id,
                    sharedTransitionScope,
                    animatedContentScope,
                    sharedBoundsEnabled,
                ),
            )
        }
        SessionActionsMenu(
            expanded = showMenu,
            onDismiss = { showMenu = false },
            interactionSource = menuInteractionSource,
            onDisconnect = actions.onClose,
            onRemoveWorktree = actions.onRemoveWorktree,
            onDelete = actions.onDelete,
        )
    }
}

@Composable
private fun RowScope.ProjectChatText(
    chat: ProjectChat,
    status: TurnActivity,
    live: Boolean,
    worktree: GatewayWorktree?,
    worktreeBranch: String?,
    titleModifier: Modifier = Modifier,
) {
    StatusCardBody(
        status = status.status,
        modifier = Modifier.weight(1f),
        headline = {
            Text(
                text = sessionTitleOrNull(chat.summary.title) ?: stringResource(R.string.sessionlist_untitled),
                style =
                    MaterialTheme.typography.titleMedium.copy(
                        fontWeight = cardTitleWeight(status.status, live),
                    ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = titleModifier,
            )
        },
        // Missing logos need a textual fallback; a known logo already identifies the agent.
        supporting =
            chat.target.name
                .takeIf {
                    chat.target.binding.icon
                        .isNullOrBlank()
                }?.let {
                    {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
        stamp = { ChatCardStamp(chat.summary.updatedAt, status) },
        footer = {
            worktreeBranch?.let {
                WorktreeBadge(
                    branch = it,
                    modifier = Modifier.padding(top = 4.dp),
                    ahead = worktree?.ahead,
                    dirty = worktree?.dirty,
                )
            }
        },
    )
}
