package com.tamimarafat.ferngeist.feature.serverlist.ui.local

import androidx.annotation.StringRes
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.feature.serverlist.R
import com.tamimarafat.ferngeist.feature.serverlist.local.LocalGatewayPhase
import com.tamimarafat.ferngeist.feature.serverlist.local.LocalGatewayStep

private enum class StepProgress { PENDING, ACTIVE, DONE }

/** What setup will do while [working] is null, then how far it has come. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LocalGatewayChecklist(
    working: LocalGatewayPhase.Working?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().animateContentSize(MaterialTheme.motionScheme.fastSpatialSpec()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        LocalGatewayStep.entries.forEach { step ->
            val progress =
                when {
                    working == null || step > working.step -> StepProgress.PENDING
                    step == working.step -> StepProgress.ACTIVE
                    else -> StepProgress.DONE
                }
            val body =
                when {
                    working == null -> step.planBody()
                    progress == StepProgress.ACTIVE -> working.describeStep().body
                    else -> null
                }
            ChecklistRow(number = step.ordinal + 1, title = step.planTitle(), body = body, progress = progress)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ChecklistRow(
    number: Int,
    @StringRes title: Int,
    @StringRes body: Int?,
    progress: StepProgress,
) {
    val active = progress == StepProgress.ACTIVE
    val spokenProgress =
        when (progress) {
            StepProgress.PENDING -> null
            StepProgress.ACTIVE -> stringResource(R.string.serverlist_local_gateway_step_active)
            StepProgress.DONE -> stringResource(R.string.serverlist_local_gateway_step_done)
        }
    Row(
        modifier =
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
                spokenProgress?.let { stateDescription = it }
                // Setup moves on by itself, so a screen reader has to hear each step.
                if (active) liveRegion = LiveRegionMode.Polite
            },
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        StepBadge(number, progress)
        Column(modifier = Modifier.weight(1f).align(Alignment.CenterVertically)) {
            Text(
                text = stringResource(title),
                style =
                    if (active) {
                        MaterialTheme.typography.titleMediumEmphasized
                    } else {
                        MaterialTheme.typography.titleMedium
                    },
            )
            body?.let {
                Text(
                    text = stringResource(it),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun StepBadge(
    number: Int,
    progress: StepProgress,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape,
        color =
            when (progress) {
                StepProgress.PENDING -> colors.surfaceContainerHighest
                StepProgress.ACTIVE -> colors.primary
                StepProgress.DONE -> colors.primaryContainer
            },
        contentColor =
            when (progress) {
                StepProgress.PENDING -> colors.onSurfaceVariant
                StepProgress.ACTIVE -> colors.onPrimary
                StepProgress.DONE -> colors.onPrimaryContainer
            },
        modifier = Modifier.size(32.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (progress == StepProgress.DONE) {
                Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
            } else {
                Text(number.toString(), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@StringRes
private fun LocalGatewayStep.planTitle(): Int =
    when (this) {
        LocalGatewayStep.ACCESS -> R.string.serverlist_local_gateway_plan_access_title
        LocalGatewayStep.INSTALL -> R.string.serverlist_local_gateway_plan_install_title
        LocalGatewayStep.START -> R.string.serverlist_local_gateway_plan_start_title
    }

@StringRes
private fun LocalGatewayStep.planBody(): Int? =
    when (this) {
        LocalGatewayStep.ACCESS -> R.string.serverlist_local_gateway_plan_access_body
        LocalGatewayStep.INSTALL -> R.string.serverlist_local_gateway_plan_install_body
        LocalGatewayStep.START -> null
    }
