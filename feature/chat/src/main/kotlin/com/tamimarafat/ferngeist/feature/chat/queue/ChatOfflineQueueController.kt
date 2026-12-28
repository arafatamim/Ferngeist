package com.tamimarafat.ferngeist.feature.chat.queue

import com.tamimarafat.ferngeist.core.model.ChatAudioData
import com.tamimarafat.ferngeist.core.model.ChatConnectionState
import com.tamimarafat.ferngeist.core.model.ChatFileData
import com.tamimarafat.ferngeist.core.model.ChatImageData
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.ChatPromptResourceLink
import com.tamimarafat.ferngeist.core.model.MessageDeliveryStatus
import com.tamimarafat.ferngeist.core.model.QueuedPromptRecord
import com.tamimarafat.ferngeist.core.model.SteerOutcome
import com.tamimarafat.ferngeist.core.model.audios
import com.tamimarafat.ferngeist.core.model.content
import com.tamimarafat.ferngeist.core.model.content.userContentBlocks
import com.tamimarafat.ferngeist.core.model.files
import com.tamimarafat.ferngeist.core.model.images
import com.tamimarafat.ferngeist.core.model.promptResourceLinks
import com.tamimarafat.ferngeist.feature.chat.ChatSessionCoordinator
import com.tamimarafat.ferngeist.feature.chat.ChatState
import com.tamimarafat.ferngeist.feature.chat.ChatViewModel
import com.tamimarafat.ferngeist.feature.chat.canStop
import com.tamimarafat.ferngeist.feature.chat.pending.proveDelivered
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Owns the durable prompt queue and the pending-message bubbles it mirrors into
 * [ChatState.pendingMessages], so [ChatViewModel] only routes send/retry intents here.
 */
internal class ChatOfflineQueueController(
    private val scope: CoroutineScope,
    private val coordinator: ChatSessionCoordinator,
    private val persistence: ChatPromptPersistence,
    private val state: StateFlow<ChatState>,
    private val update: (ChatState.() -> ChatState) -> Unit,
) {
    /** Queue of locally-created prompts that have not been delivered to the server yet. */
    private val offlineQueue = OfflineQueue()

    /** Restores [offlineQueue] from [store] at most once per view model. */
    private var pendingPromptsRestored = false

    /** Serializes [persistQueue] writes so a slower, older snapshot cannot land last. */
    private val persistMutex = Mutex()

    /** The clientId of the prompt currently being dispatched via [flushOfflineQueue].
     *  Used to wire the operation-error callback back to the specific SENDING bubble. */
    private var inFlightClientId: String? = null

    /** The prompt whose turn is running, kept durable until that turn ends; see [sendWhenIdle]. */
    private var dispatchedPrompt: PendingPrompt? = null

    /** Prompts whose steer the agent has not answered yet, kept durable until it does. */
    private val steeringPrompts = mutableListOf<PendingPrompt>()

    /** Guards [flushOfflineQueue] so overlapping sessionReady/retry calls cannot interleave. */
    private val flushMutex = Mutex()
    private var reconnectKickJob: Job? = null

    /**
     * Marks the prompt currently being dispatched FAILED after an operation error, so it
     * stays visible for manual retry.
     */
    fun failInFlightPrompt() {
        val clientId = inFlightClientId ?: return
        inFlightClientId = null
        update {
            val updated =
                pendingMessages.map { msg ->
                    if (msg.clientId == clientId &&
                        msg.status == MessageDeliveryStatus.SENDING
                    ) {
                        msg.copy(status = MessageDeliveryStatus.FAILED)
                    } else {
                        msg
                    }
                }
            copy(pendingMessages = updated)
        }
    }

    /**
     * Restores the prompts a previous screen lifetime persisted (see [persistQueue]) into
     * [offlineQueue] and [ChatState.pendingMessages], then gives them a path forward: an
     * immediate flush when the session is already live, otherwise the reconnect the offline
     * enqueue path uses, so a restored prompt stays QUEUED until the session is ready
     * instead of being marked FAILED by a flush that cannot dispatch it yet.
     *
     * Guarded so a second call cannot duplicate the queue.
     */
    suspend fun restorePendingPrompts() {
        if (pendingPromptsRestored) return
        pendingPromptsRestored = true
        val records = persistence.restore()
        if (records.isEmpty()) return
        records.forEach { record ->
            val prompt =
                PendingPrompt(
                    clientId = record.clientId,
                    text = record.text,
                    images = record.images,
                    files = record.files,
                    audios = record.audios,
                    resourceLinks = record.resourceLinks,
                    dispatched = record.dispatched,
                )
            if (record.steered) {
                update { copy(pendingMessages = pendingMessages + prompt.bubble(MessageDeliveryStatus.FAILED)) }
                return@forEach
            }
            offlineQueue.enqueue(prompt)
            // A dispatched prompt was sent, fate unknown: as SENDING the transcript's copy replaces
            // its bubble like any echo, instead of a QUEUED twin lingering until the resend settles.
            val status = if (prompt.dispatched) MessageDeliveryStatus.SENDING else MessageDeliveryStatus.QUEUED
            update { copy(pendingMessages = pendingMessages + prompt.bubble(status)) }
        }
        val canSendNow =
            state.value.isSessionReady && state.value.connectionState == ChatConnectionState.Connected
        if (canSendNow) {
            flushOfflineQueue()
        } else {
            kickReconnect()
        }
    }

    /**
     * Persists [offlineQueue] for this chat so a screen teardown cannot silently drop a
     * queued prompt. The snapshot is taken at write time under [persistMutex], so an older
     * write can never land after a newer one.
     */
    suspend fun persistQueue() {
        persistMutex.withLock {
            val records =
                listOfNotNull(dispatchedPrompt).map { it.record() } +
                    steeringPrompts.map { it.record(steered = true) } +
                    offlineQueue.snapshot().map { it.record() }
            persistence.save(records)
        }
    }

    /**
     * Optimistically adds a user bubble with [MessageDeliveryStatus.QUEUED] and
     * stores the prompt in [offlineQueue] for later delivery.
     *
     * Suspends only for the queue persist; the sole caller is the suspend intent
     * dispatch path, so no signature ripples.
     */
    suspend fun enqueuePrompt(
        text: String,
        images: List<ChatImageData>,
        files: List<ChatFileData>,
        audios: List<ChatAudioData> = emptyList(),
        resourceLinks: List<ChatPromptResourceLink> = emptyList(),
    ) {
        if (!hasPromptContent(text, images, files, audios, resourceLinks)) return
        val prompt = newPrompt(text, images, files, audios, resourceLinks)
        val queued = offlineQueue.append(prompt)
        update { copy(pendingMessages = pendingMessages.withQueued(queued, prompt)) }
        if (state.value.connectionState != ChatConnectionState.Connected) {
            kickReconnect()
        }
        persistQueue()
    }

    /**
     * Ensures a single reconnect attempt is in flight so a prompt queued while
     * offline has a path forward. The next enqueue re-triggers once this settles.
     */
    private fun kickReconnect() {
        if (reconnectKickJob?.isActive == true) return
        reconnectKickJob = scope.launch { coordinator.reconnect() }
    }

    /**
     * Enqueues the prompt then immediately tries to send it while the session is ready.
     * Used by the view model's intent handling for the online-send path so the offline
     * queue is always the source of truth and the flush path is uniform.
     */
    suspend fun enqueueThenSend(
        text: String,
        images: List<ChatImageData>,
        files: List<ChatFileData>,
        audios: List<ChatAudioData> = emptyList(),
        resourceLinks: List<ChatPromptResourceLink> = emptyList(),
    ) {
        if (!hasPromptContent(text, images, files, audios, resourceLinks)) return
        val prompt = newPrompt(text, images, files, audios, resourceLinks)
        val queued = offlineQueue.append(prompt)
        update { copy(pendingMessages = pendingMessages.withQueued(queued, prompt)) }
        persistQueue()
        flushOfflineQueue()
    }

    /**
     * Drains [offlineQueue] in FIFO order under [flushMutex], one prompt per turn.
     *
     * Each send first waits for the agent to be idle. The mutex alone only covered
     * turns this view model started: a screen re-entered mid-turn (or a restored queue)
     * sent its prompt straight into the running turn. Only [forceSend] reaches into one.
     *
     * Each prompt transitions QUEUED -> SENDING *without* being removed from
     * [ChatState.pendingMessages].  The pending bubble stays visible until:
     * - The reducer echo arrives via the snapshot path (SENT: the echo replaces it), or
     * - The send returns false (FAILED: no bridge), or
     * - An operation error fires while the prompt is in-flight (FAILED).
     */
    suspend fun flushOfflineQueue() {
        flushMutex.withLock {
            while (!offlineQueue.isEmpty) {
                state.first { !it.turnRunning }
                val prompt = offlineQueue.snapshot().firstOrNull() ?: break
                if (prompt.dispatched) {
                    settleDispatched(prompt)
                } else {
                    offlineQueue.dequeue()
                    sendWhenIdle(prompt)
                }
            }
        }
    }

    /**
     * Settles a prompt restored as dispatched once its turn (if it runs on) ends and an attach has
     * shown what the gateway remembers. Delivered: dropped. Otherwise it is resent, under its id,
     * only to a gateway that refuses a repeat; anywhere else a resend could run it twice, so it is
     * left FAILED for the user to resend. Never steered: only `session/prompt` carries its id.
     */
    private suspend fun settleDispatched(prompt: PendingPrompt) {
        val settled = state.first { !it.turnRunning && it.dropsRepeatPrompts != null }
        val delivered = settled.messages.proveDelivered(prompt.clientId)
        offlineQueue.removeByClientId(prompt.clientId)
        when {
            delivered -> update { copy(pendingMessages = pendingMessages.filterNot { it.clientId == prompt.clientId }) }
            settled.dropsRepeatPrompts == true -> return sendWhenIdle(prompt)
            else -> update { copy(pendingMessages = pendingMessages.failing(prompt)) }
        }
        persistQueue()
    }

    /** Sends [prompt]; the send lasts the whole turn. */
    private suspend fun sendWhenIdle(prompt: PendingPrompt) {
        // Transition QUEUED -> SENDING, keep the bubble visible.
        inFlightClientId = prompt.clientId
        setPendingStatus(prompt.clientId, MessageDeliveryStatus.QUEUED, MessageDeliveryStatus.SENDING)
        dispatchedPrompt = prompt.copy(dispatched = true)
        persistQueue()
        val dispatched = coordinator.sendMessage(prompt)
        inFlightClientId = null
        dispatchedPrompt = null
        // A send that failed after the agent took the prompt (a dropped connection) lost only its reply.
        if (!dispatched && !state.value.messages.proveDelivered(prompt.clientId)) {
            // No bridge / not ready / unsupported -> mark FAILED immediately. The facade
            // has already reported the cause; a second generic error would replace it.
            // The runtime's local copy may already have reconciled the bubble away; the
            // failed send rolled that copy back, so the bubble comes back FAILED.
            update { copy(pendingMessages = pendingMessages.failing(prompt)) }
        }
        // Only now is the durable copy dropped, and deliberately not from a
        // finally: until the send resolves the stored snapshot still holds
        // this prompt as dispatched, so a screen teardown or process death
        // mid-turn restores it for [settleDispatched].
        persistQueue()
    }

    /**
     * Hands a prompt to the running turn; the agent feeds it to the model at its next
     * step. SENDING lets the runtime's local copy reconcile the bubble away as a normal
     * send's echo does. A prompt the agent does not take goes back to the front and
     * waits for the turn to end. One whose request was cut off is left FAILED for the user to
     * resend: the agent may already have it.
     */
    private suspend fun steerIntoTurn(prompt: PendingPrompt) {
        // Out of the queue before anything suspends, or a flush waking on the turn's end sends it too.
        offlineQueue.removeByClientId(prompt.clientId)
        steeringPrompts += prompt
        setPendingStatus(prompt.clientId, MessageDeliveryStatus.QUEUED, MessageDeliveryStatus.SENDING)
        persistQueue()
        val outcome = coordinator.steerMessage(prompt)
        steeringPrompts -= prompt
        when (outcome) {
            SteerOutcome.INJECTED, SteerOutcome.STARTED_NEW_TURN -> {
                // Taken: the transcript's copy replaces the bubble.
            }

            SteerOutcome.NOT_CONSUMED -> {
                offlineQueue.enqueueFirst(prompt)
                setPendingStatus(prompt.clientId, MessageDeliveryStatus.SENDING, MessageDeliveryStatus.QUEUED)
            }

            SteerOutcome.UNCONFIRMED -> {
                update { copy(pendingMessages = pendingMessages.failing(prompt)) }
            }
        }
        persistQueue()
        // The flush that was waiting on the turn may have found the queue empty and finished.
        flushOfflineQueue()
    }

    /**
     * Gets [clientId]'s prompt to the agent now, folded together with every prompt queued ahead
     * of it so they all go at once: steered into the running turn when the agent can take it
     * there, otherwise by stopping that turn so it opens the next one. Prompts behind it keep
     * waiting. It keeps [clientId]'s bubble, whose content becomes the folded prompt the echo
     * will carry.
     */
    suspend fun forceSend(clientId: String) {
        val (merged, folded) = offlineQueue.foldThrough(clientId) ?: return
        update { copy(pendingMessages = pendingMessages.foldedInto(merged, folded)) }
        // Never into a turn already stopping: the agent can drop what it has not read yet.
        val steerable = state.value.canStop && state.value.supportsSteering && !merged.dispatched
        if (steerable) return steerIntoTurn(merged)
        persistQueue()
        if (state.value.turnRunning) coordinator.cancelStreaming()
        // Normally a flush is already waiting on the turn; this covers one that is not.
        flushOfflineQueue()
    }

    /** Drops a prompt the user no longer wants sent. One already in flight cannot be recalled. */
    suspend fun removeQueuedMessage(clientId: String) {
        val pending = state.value.pendingMessages.firstOrNull { it.clientId == clientId } ?: return
        if (pending.status == MessageDeliveryStatus.SENDING) return
        offlineQueue.removeByClientId(clientId)
        update { copy(pendingMessages = pendingMessages.filterNot { it.clientId == clientId }) }
        persistQueue()
    }

    /** Moves [clientId]'s pending bubble from [from] to [to]; any other status stays. */
    private fun setPendingStatus(
        clientId: String,
        from: MessageDeliveryStatus,
        to: MessageDeliveryStatus,
    ) = update { copy(pendingMessages = pendingMessages.withStatus(clientId, from, to)) }

    /** Retries a single FAILED message by re-enqueueing it and flushing.
     *  Other QUEUED prompts are preserved in FIFO order. */
    suspend fun retryMessage(clientId: String) {
        val pendingMessage = state.value.pendingMessages.firstOrNull { it.clientId == clientId }
        if (pendingMessage == null || pendingMessage.status != MessageDeliveryStatus.FAILED) return

        val prompt =
            PendingPrompt(
                clientId = clientId,
                text = pendingMessage.content,
                images = pendingMessage.images,
                files = pendingMessage.files,
                audios = pendingMessage.audios,
                resourceLinks = pendingMessage.promptResourceLinks,
            )
        // Remove existing queue entry for this clientId, then enqueue at the back.
        offlineQueue.removeByClientId(clientId)
        offlineQueue.enqueue(prompt)
        persistQueue()
        // Reset the bubble's status from FAILED to QUEUED so flushOfflineQueue
        // can transition it QUEUED -> SENDING and the echo-reconcile in
        // applySnapshot can remove it on delivery confirmation.
        setPendingStatus(clientId, MessageDeliveryStatus.FAILED, MessageDeliveryStatus.QUEUED)
        flushOfflineQueue()
    }
}

/**
 * The durable copy of one chat's queue, keyed by the chat's real session id. Nothing is read
 * or written while the chat still has no id (a create-on-arrival chat before the facade mints one).
 */
internal class ChatPromptPersistence(
    private val store: PendingPromptStore,
    private val serverId: String,
    private val durableSessionId: () -> String?,
) {
    suspend fun restore(): List<QueuedPromptRecord> {
        val queueId = durableSessionId() ?: return emptyList()
        return store.restore(serverId, queueId)
    }

    suspend fun save(records: List<QueuedPromptRecord>) {
        val queueId = durableSessionId() ?: return
        store.save(serverId, queueId, records)
    }
}

private fun List<ChatMessage>.withStatus(
    clientId: String,
    from: MessageDeliveryStatus,
    to: MessageDeliveryStatus,
): List<ChatMessage> = map { if (it.clientId == clientId && it.status == from) it.copy(status = to) else it }

/** Gives [merged]'s bubble the folded content and drops the bubbles of the prompts it [folded] in. */
private fun List<ChatMessage>.foldedInto(
    merged: PendingPrompt,
    folded: Set<String>,
): List<ChatMessage> =
    mapNotNull {
        when (it.clientId) {
            merged.clientId -> {
                it.copy(
                    contentBlocks =
                        userContentBlocks(
                            merged.text,
                            merged.images,
                            merged.files,
                            merged.audios,
                            merged.resourceLinks,
                        ),
                )
            }

            in folded -> {
                null
            }

            else -> {
                it
            }
        }
    }

/**
 * Shows [prompt] as a QUEUED bubble, or, when [OfflineQueue.append] joined it onto an earlier
 * prompt ([queued]), gives that prompt's bubble the joined content.
 */
private fun List<ChatMessage>.withQueued(
    queued: PendingPrompt,
    prompt: PendingPrompt,
): List<ChatMessage> =
    if (queued.clientId == prompt.clientId) {
        this + prompt.bubble(MessageDeliveryStatus.QUEUED)
    } else {
        foldedInto(queued, emptySet())
    }

/** [prompt]'s bubble FAILED: a SENDING one flips, and one already reconciled away comes back. */
private fun List<ChatMessage>.failing(prompt: PendingPrompt): List<ChatMessage> =
    if (any { it.clientId == prompt.clientId }) {
        withStatus(prompt.clientId, MessageDeliveryStatus.SENDING, MessageDeliveryStatus.FAILED)
    } else {
        this + prompt.bubble(MessageDeliveryStatus.FAILED)
    }

private fun newPrompt(
    text: String,
    images: List<ChatImageData>,
    files: List<ChatFileData>,
    audios: List<ChatAudioData>,
    resourceLinks: List<ChatPromptResourceLink>,
) = PendingPrompt(
    clientId =
        java.util.UUID
            .randomUUID()
            .toString(),
    text = text,
    images = images,
    files = files,
    audios = audios,
    resourceLinks = resourceLinks,
)

private fun PendingPrompt.record(steered: Boolean = false) =
    QueuedPromptRecord(
        clientId = clientId,
        text = text,
        images = images,
        files = files,
        audios = audios,
        resourceLinks = resourceLinks,
        dispatched = dispatched,
        steered = steered,
    )

private fun PendingPrompt.bubble(status: MessageDeliveryStatus) =
    ChatMessage(
        id = clientId,
        role = ChatMessage.Role.USER,
        contentBlocks = userContentBlocks(text, images, files, audios, resourceLinks),
        status = status,
        clientId = clientId,
    )

private fun hasPromptContent(
    text: String,
    images: List<ChatImageData>,
    files: List<ChatFileData>,
    audios: List<ChatAudioData>,
    resourceLinks: List<ChatPromptResourceLink>,
): Boolean =
    text.isNotBlank() || images.isNotEmpty() || files.isNotEmpty() || audios.isNotEmpty() || resourceLinks.isNotEmpty()
