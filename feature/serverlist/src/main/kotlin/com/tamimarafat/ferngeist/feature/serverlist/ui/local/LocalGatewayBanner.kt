package com.tamimarafat.ferngeist.feature.serverlist.ui.local

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.tamimarafat.ferngeist.core.common.ui.handCursor
import com.tamimarafat.ferngeist.feature.serverlist.R
import com.tamimarafat.ferngeist.feature.serverlist.local.LocalGatewayFailure
import com.tamimarafat.ferngeist.feature.serverlist.local.LocalGatewayIntent
import com.tamimarafat.ferngeist.feature.serverlist.local.LocalGatewayPhase
import com.tamimarafat.ferngeist.feature.serverlist.local.LocalGatewayViewModel
import com.tamimarafat.ferngeist.feature.serverlist.local.offersStart
import com.tamimarafat.ferngeist.feature.serverlist.local.offersStop
import com.tamimarafat.ferngeist.core.common.R as CommonR

/** Offers to start the saved gateway on this phone while Porthole is not running it. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun LocalGatewayBanner(
    onConnect: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LocalGatewayViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LocalGatewayEffects(viewModel) { onConnect() }
    val motion = MaterialTheme.motionScheme
    AnimatedContent(
        targetState = state.phase.takeIf { state.offersStart },
        contentKey = { it != null },
        transitionSpec = {
            fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) using
                SizeTransform { _, _ -> motion.defaultSpatialSpec() }
        },
        label = "LocalGatewayBanner",
        modifier = modifier.fillMaxWidth(),
    ) { phase ->
        if (phase == null) {
            // Full width, so the card only ever grows downwards.
            Spacer(Modifier.fillMaxWidth())
        } else {
            LocalGatewayBannerCard(
                phase = phase,
                onStart = { viewModel.dispatch(LocalGatewayIntent.Start) },
                // A start that failed may need the full setup: reinstall or pair again.
                onRepair = {
                    state.existing?.let { viewModel.dispatch(LocalGatewayIntent.SetUp(it.name)) }
                },
            )
        }
    }
}

/** True while [LocalGatewayBanner] on the same screen already explains why the gateway is silent. */
@Composable
internal fun localGatewayBannerShows(viewModel: LocalGatewayViewModel = hiltViewModel()): Boolean {
    val state by viewModel.state.collectAsStateWithLifecycle()
    return state.offersStart
}

/** Sets the saved gateway up again; [LocalGatewayBanner] on the same screen shows how that goes. */
@Composable
internal fun repairLocalGateway(viewModel: LocalGatewayViewModel = hiltViewModel()): () -> Unit =
    {
        val existing = viewModel.state.value.existing
        if (existing != null) viewModel.dispatch(LocalGatewayIntent.SetUp(existing.name))
    }

/** Stops the running gateway on this phone; once stopped, [LocalGatewayBanner] offers the start. */
@Composable
internal fun StopLocalGatewayButton(viewModel: LocalGatewayViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    if (!state.offersStop) return
    var asking by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { asking = true }, modifier = Modifier.handCursor()) {
        Text(stringResource(R.string.serverlist_local_gateway_stop))
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.serverlist_local_gateway_stop_title)) },
            text = { Text(stringResource(R.string.serverlist_local_gateway_stop_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        asking = false
                        viewModel.dispatch(LocalGatewayIntent.Stop)
                    },
                    modifier = Modifier.handCursor(),
                ) {
                    Text(stringResource(R.string.serverlist_local_gateway_stop))
                }
            },
            dismissButton = {
                TextButton(onClick = { asking = false }, modifier = Modifier.handCursor()) {
                    Text(stringResource(R.string.serverlist_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LocalGatewayBannerCard(
    phase: LocalGatewayPhase,
    onStart: () -> Unit,
    onRepair: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val copy = phase.describeInBanner()
    Card(
        shape = MaterialTheme.shapes.large,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                copy.icon?.let {
                    Icon(it, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(
                    // Starting moves on by itself, so a screen reader has to hear each phase.
                    modifier =
                        Modifier.weight(1f).semantics(mergeDescendants = true) {
                            liveRegion = LiveRegionMode.Polite
                        },
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(CommonR.string.common_on_this_device),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(stringResource(copy.title), style = MaterialTheme.typography.titleMediumEmphasized)
                    copy.body?.let {
                        Text(
                            text = stringResource(it),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            (phase as? LocalGatewayPhase.Failed)?.detail?.let {
                // The banner cannot scroll, so a long message must not push the actions off screen.
                LocalGatewayFailureDetail(it, maxLines = 4)
            }
            if (phase is LocalGatewayPhase.Working) {
                LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                BannerActions(phase, copy.link, onStart, onRepair)
            }
        }
    }
}

@Composable
private fun BannerActions(
    phase: LocalGatewayPhase,
    link: PortholeLink?,
    onStart: () -> Unit,
    onRepair: () -> Unit,
) {
    val openPorthole = rememberPortholeOpener()
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) {
        if (phase == LocalGatewayPhase.PortholeMissing && link != null) {
            BannerButton(link.label) { openPorthole(link) }
            return@FlowRow
        }
        link?.let {
            TextButton(onClick = { openPorthole(it) }, modifier = Modifier.handCursor()) {
                Text(stringResource(it.label))
            }
        }
        if (phase is LocalGatewayPhase.Failed) {
            BannerButton(R.string.serverlist_local_gateway_try_again, onRepair)
        } else {
            BannerButton(R.string.serverlist_local_gateway_start, onStart)
        }
    }
}

@Composable
private fun BannerButton(
    @StringRes label: Int,
    onClick: () -> Unit,
) {
    Button(onClick = onClick, modifier = Modifier.handCursor()) { Text(stringResource(label)) }
}

@Preview(showBackground = true, widthDp = 412)
@Composable
private fun LocalGatewayBannerPreview() {
    MaterialExpressiveTheme {
        Column {
            listOf(
                LocalGatewayPhase.Ready,
                LocalGatewayPhase.PortholeMissing,
                LocalGatewayPhase.Failed(LocalGatewayFailure.START_FAILED, "listen tcp: address already in use"),
            ).forEach { LocalGatewayBannerCard(it, onStart = {}, onRepair = {}) }
        }
    }
}
