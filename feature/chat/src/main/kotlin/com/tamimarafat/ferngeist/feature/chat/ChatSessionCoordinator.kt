package com.tamimarafat.ferngeist.feature.chat

import com.tamimarafat.ferngeist.core.model.ChatAgentCapabilities
import com.tamimarafat.ferngeist.core.model.ChatConfigCategory
import com.tamimarafat.ferngeist.core.model.ChatConfigOption
import com.tamimarafat.ferngeist.core.model.ChatConfigValue
import com.tamimarafat.ferngeist.core.model.ChatSessionFacade
import com.tamimarafat.ferngeist.core.model.ChatSessionSnapshot
import com.tamimarafat.ferngeist.core.model.PromptExtras
import com.tamimarafat.ferngeist.core.model.SteerOutcome
import com.tamimarafat.ferngeist.feature.chat.queue.PendingPrompt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * Thin adapter that wraps [ChatSessionFacade] and exposes a callback-based
 * API for [ChatViewModel].
 *
 * All ACP-specific logic lives in the [ChatSessionFacade] implementation
 * (the ACP bridge's `AcpChatSessionFacade`).
 * This coordinator has zero ACP imports.
 */
internal class ChatSessionCoordinator(
    scope: CoroutineScope,
    private val facade: ChatSessionFacade,
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        /** Emitted before any snapshot is delivered. */
        suspend fun onLoadStarted()

        /** Called for every session snapshot update. */
        suspend fun onSnapshot(snapshot: ChatSessionSnapshot)

        /** Emitted when the session has finished loading and is ready for use. */
        suspend fun onSessionReady()

        /** Surfaces a fatal load error to the UI. */
        suspend fun onLoadFailed(message: String)

        /** Surfaces a non-fatal operational error to the UI. */
        suspend fun onOperationError(
            message: String,
            stopStreaming: Boolean,
        )

        /** Emitted when a model change is confirmed by the server. */
        suspend fun onModelUpdated()

        /** Updates UI capability flags (images, embedded context, etc.). */
        suspend fun onCapabilitiesChanged(capabilities: ChatAgentCapabilities)

        val stopRequested: Boolean

        /** A stop reached the agent: the turn is stopping, so the stop is spent until it ends. */
        suspend fun onStopSent()
    }

    private val stopMutex = Mutex()

    init {
        // Connection state -> facade recovery decisions (StateFlow)
        scope.launch {
            facade.connectionState.collect { state ->
                facade.onConnectionStateChanged(state)
            }
        }

        // Session snapshot + capabilities (StateFlow) - combined in single coroutine
        scope.launch {
            combine(facade.sessionSnapshot, facade.agentCapabilities) { snapshot, caps ->
                Pair(snapshot, caps)
            }.collect { (snapshot, caps) ->
                snapshot?.let { callbacks.onSnapshot(it) }
                callbacks.onCapabilitiesChanged(caps)
            }
        }

        // One-shot event flows (SharedFlow) - separate launches but grouped logically
        scope.launch { facade.sessionReady.collect { callbacks.onSessionReady() } }
        scope.launch { facade.loadFailed.collect { callbacks.onLoadFailed(it) } }
        scope.launch { facade.operationError.collect { callbacks.onOperationError(it.message, it.stopStreaming) } }
        scope.launch { facade.modelUpdated.collect { callbacks.onModelUpdated() } }
    }

    /** Starts session load, then delegates to the facade. */
    suspend fun loadSession() {
        callbacks.onLoadStarted()
        loadGuarded { facade.loadSession() }
    }

    /**
     * Cache-first attach: paints the last rendered snapshot instantly (no
     * reconnect, no transcript wipe), then revalidates in the background.
     * Warm transport hit still wins — it reattaches live observers.
     */
    suspend fun attachCachedThenLoad() {
        val cached = facade.cachedSnapshot()
        if (cached != null) {
            callbacks.onSnapshot(cached)
            callbacks.onSessionReady()
        } else {
            callbacks.onLoadStarted()
        }
        loadGuarded {
            if (!facade.tryRestoreWarmSession()) {
                if (cached == null) facade.loadSession() else facade.loadSessionQuietly()
            }
        }
    }

    /**
     * Runs a facade load, reporting an escaping failure through [Callbacks.onLoadFailed].
     *
     * Loading reaches the network from the main dispatcher, so an exception leaving
     * this call does not become an error the screen can render: it kills the process
     * (or, caught further up, strands the screen in its loading state with no
     * message). The facade's own failures are already surfaced as events — this only
     * catches what escapes them.
     */
    private suspend fun loadGuarded(load: suspend () -> Unit) {
        runCatching { load() }.onFailure { error ->
            when (error) {
                // The screen closed mid-load, and an error (not an exception) is not ours to show.
                is CancellationException, !is Exception -> {
                    throw error
                }

                else -> {
                    callbacks.onLoadFailed(
                        error.message?.takeIf { it.isNotBlank() }
                            ?: "Could not load this session. Check connection and retry.",
                    )
                }
            }
        }
    }

    suspend fun authenticate(methodId: String) {
        loadGuarded { facade.authenticate(methodId) }
    }

    /** Sends a chat message via the facade. Returns true when dispatched; false when no bridge. */
    suspend fun sendMessage(prompt: PendingPrompt): Boolean =
        facade.sendMessage(
            prompt.text,
            prompt.images,
            prompt.files,
            prompt.clientId,
            PromptExtras(prompt.audios, prompt.resourceLinks),
        )

    suspend fun steerMessage(prompt: PendingPrompt): SteerOutcome =
        facade.steerMessage(
            prompt.text,
            prompt.images,
            prompt.files,
            prompt.clientId,
            PromptExtras(prompt.audios, prompt.resourceLinks),
        )

    /** Ensures the transport is (re)connecting so queued prompts can drain. */
    suspend fun reconnect() {
        facade.reconnect()
    }

    /** Requests a streaming cancellation; one that did not go out leaves the stop available. */
    suspend fun cancelStreaming() {
        if (!stopMutex.tryLock()) return
        try {
            if (!callbacks.stopRequested && facade.cancelStreaming()) callbacks.onStopSent()
        } finally {
            stopMutex.unlock()
        }
    }

    /** Updates a session configuration option. */
    suspend fun setConfigOption(
        optionId: String,
        value: ChatConfigValue,
    ) {
        val model =
            facade.sessionSnapshot.value
                ?.configOptions
                ?.firstOrNull {
                    it.id == optionId && it.category == ChatConfigCategory.Model
                } as? ChatConfigOption.Select
        val current = model?.currentValue?.let { ChatConfigValue.StringValue(it) }
        if (value != current) facade.setConfigOption(optionId, value)
    }

    /** Grants a permission prompt for a tool call. */
    suspend fun grantPermission(
        toolCallId: String,
        optionId: String,
    ) {
        facade.grantPermission(toolCallId, optionId)
    }

    /** Denies a permission prompt for a tool call. */
    suspend fun denyPermission(toolCallId: String) {
        facade.denyPermission(toolCallId)
    }

    /** Submits a pending elicitation form with the user's answers. */
    suspend fun submitElicitation(
        key: String,
        values: Map<String, com.tamimarafat.ferngeist.core.model.ChatElicitationValue>,
    ) {
        facade.submitElicitation(key, values)
    }

    /** Declines a pending elicitation. */
    suspend fun declineElicitation(key: String) {
        facade.declineElicitation(key)
    }

    /** Cancels a pending elicitation. */
    suspend fun cancelElicitation(key: String) {
        facade.cancelElicitation(key)
    }

    /** Clears any facade resources when the view model is torn down. */
    fun clear() {
        facade.clear()
    }
}
