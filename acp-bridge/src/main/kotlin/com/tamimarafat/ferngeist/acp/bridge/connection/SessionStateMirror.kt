package com.tamimarafat.ferngeist.acp.bridge.connection

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.client.ClientSession
import com.agentclientprotocol.model.AcpCreatedSessionResponse
import com.tamimarafat.ferngeist.acp.bridge.session.AppSessionEvent
import com.tamimarafat.ferngeist.acp.bridge.session.SessionConfigChoice
import com.tamimarafat.ferngeist.acp.bridge.session.SessionMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

/*
 * Mirrors a [ClientSession]'s capability state (modes, models, config options) into app events.
 * Modes and config options start from the opening reply; their later changes arrive as session
 * updates. Keeping the mapping here leaves the gateway to the RPC paths.
 */

/**
 * Emits the session's initial capability state from [setup], the reply that opened it. Called
 * before the bridge is marked ready, so the events land in its replay buffer.
 */
@OptIn(UnstableApi::class)
internal suspend fun ClientSession.pushInitialState(
    setup: AcpCreatedSessionResponse,
    emit: suspend (AppSessionEvent) -> Unit,
) {
    // The reply, not the SDK's session state: a load's older replayed updates overwrite that.
    setup.modes?.let { state ->
        val modes = state.availableModes.map { SessionMode(it.id.value, it.name, it.description) }
        emit(AppSessionEvent.ModesUpdated(modes = modes, currentModeId = state.currentModeId.value))
    }
    if (modelsSupported) pushInitialModels(emit)
    setup.configOptions?.let { options ->
        emit(AppSessionEvent.ConfigOptionsUpdated(options.map(AcpSessionUpdateMapper::mapSdkConfigOption)))
    }
}

@OptIn(UnstableApi::class)
private suspend fun ClientSession.pushInitialModels(emit: suspend (AppSessionEvent) -> Unit) {
    val current = currentModel.value.value
    val modelChoices =
        availableModels.map { model ->
            SessionConfigChoice(
                id = model.modelId.value,
                label = model.name,
                value = model.modelId.value,
                description = model.description,
            )
        }
    emit(
        AppSessionEvent.LegacyModelOptionsUpdated(
            choices = modelChoices,
            currentModelId = current,
        ),
    )
    // The SDK exposes currentModel on the session object but not a
    // corresponding SessionUpdate.CurrentModelUpdate event for
    // notify() consumers, so we mirror the initial selection into app state.
    emit(AppSessionEvent.ModelSelectionConfirmed(current))
}

/**
 * Forwards later model changes, which have no session update, through [emit]. The subscription
 * runs in [scope]; the returned job is cancelled when the session is cleared.
 *
 * `drop(1)` skips the current value, which [pushInitialState] already emitted.
 */
@OptIn(UnstableApi::class)
internal fun ClientSession.observeModelChanges(
    scope: CoroutineScope,
    emit: suspend (AppSessionEvent) -> Unit,
): Job? {
    if (!modelsSupported) return null
    return currentModel
        .drop(1)
        .onEach { newModelId ->
            emit(AppSessionEvent.ModelSelectionConfirmed(newModelId.value))
        }.launchIn(scope)
}
