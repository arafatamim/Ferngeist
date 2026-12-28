package com.tamimarafat.ferngeist.feature.serverlist.ui.local

import android.app.PendingIntent
import android.content.IntentSender
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.tamimarafat.ferngeist.feature.serverlist.local.LocalGatewayEffect
import com.tamimarafat.ferngeist.feature.serverlist.local.LocalGatewayIntent
import com.tamimarafat.ferngeist.feature.serverlist.local.LocalGatewayViewModel

/** Keeps [viewModel] current and carries out its effects; Porthole's screens open from here. */
@Composable
fun LocalGatewayEffects(
    viewModel: LocalGatewayViewModel,
    onConnect: (gatewayId: String) -> Unit,
) {
    val currentOnConnect by rememberUpdatedState(onConnect)
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
            viewModel.dispatch(LocalGatewayIntent.UserReturned)
        }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.dispatch(LocalGatewayIntent.Refresh) }
    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is LocalGatewayEffect.AskUser -> {
                    if (!launchPorthole(effect.intent, launcher::launch)) {
                        viewModel.dispatch(LocalGatewayIntent.UserReturned)
                    }
                }

                is LocalGatewayEffect.Connected -> {
                    currentOnConnect(effect.gatewayId)
                }
            }
        }
    }
}

/** Porthole's intents are one-shot and expire, and an expired one throws. */
private fun launchPorthole(
    intent: PendingIntent,
    launch: (IntentSenderRequest) -> Unit,
): Boolean =
    try {
        launch(IntentSenderRequest.Builder(intent).build())
        true
    } catch (_: IntentSender.SendIntentException) {
        false
    }
