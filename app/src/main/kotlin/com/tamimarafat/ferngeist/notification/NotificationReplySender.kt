package com.tamimarafat.ferngeist.notification

import android.util.Log
import com.tamimarafat.ferngeist.R
import com.tamimarafat.ferngeist.core.model.ChatConnectionState
import com.tamimarafat.ferngeist.core.model.ChatLoadState
import com.tamimarafat.ferngeist.core.model.ChatSessionFacade
import com.tamimarafat.ferngeist.core.model.ChatSessionFacadeFactory
import com.tamimarafat.ferngeist.core.model.ChatSessionSnapshot
import com.tamimarafat.ferngeist.core.model.QueuedPromptRecord
import com.tamimarafat.ferngeist.feature.chat.pending.proveDelivered
import com.tamimarafat.ferngeist.feature.chat.queue.ChatPromptArbiter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** How long a reply waits for its chat to attach, including a reconnect, before it counts as failed. */
private const val ATTACH_TIMEOUT_MS = 120_000L
private const val TAG = "NotificationReplySender"

/**
 * Sends the replies typed on notifications. Each is stored in the chat's own prompt queue until
 * its turn ends, so a reply that fails, or whose process dies, is settled when the chat opens.
 * A chat screen that opens first takes the reply over; see [ChatPromptArbiter].
 */
@Singleton
internal class NotificationReplySender
    @Inject
    constructor(
        private val facades: ChatSessionFacadeFactory,
        private val prompts: ChatPromptArbiter,
        private val cards: ReplyCards,
    ) {
        // Main: the hub's chat table is confined to the main thread.
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

        /** Each chat's latest unfinished reply, which its next one waits for. */
        private val latest = mutableMapOf<String, Job>()

        private val _busy = MutableStateFlow(false)

        /** True while a reply is in flight, so the foreground service must stay up. */
        val busy: StateFlow<Boolean> = _busy.asStateFlow()

        /** Called on main. */
        fun send(reply: NotificationReply) {
            cards.acknowledge(reply)
            val chatId = reply.target.chatId
            val previous = latest[chatId]
            _busy.value = true
            latest[chatId] =
                scope.launch {
                    try {
                        deliver(reply, previous)
                    } finally {
                        latest.remove(chatId, coroutineContext.job)
                        _busy.value = latest.isNotEmpty()
                    }
                }
        }

        private suspend fun deliver(
            reply: NotificationReply,
            previous: Job?,
        ) {
            val target = reply.target
            val record = QueuedPromptRecord(clientId = UUID.randomUUID().toString(), text = reply.text)
            var failure = R.string.notification_reply_not_sent
            val sent =
                guarded {
                    prompts.hold(target.serverId, target.sessionId, record)
                    previous?.join()
                    sendThroughChat(target, record) { failure = R.string.notification_reply_unconfirmed }
                }
            if (sent) {
                // A copy that cannot be removed stays marked dispatched, and the chat settles it when it opens.
                guarded {
                    prompts.release(target.serverId, target.sessionId, record.clientId)
                    true
                }
            } else if (prompts.holds(record.clientId)) {
                cards.fail(reply, record.clientId, failure)
            }
        }

        /** Runs [step]; an exception escaping it counts as false, as uncaught here it would kill the process. */
        private suspend fun guarded(step: suspend () -> Boolean): Boolean =
            runCatching { step() }.getOrElse { error ->
                if (error is CancellationException || error !is Exception) throw error
                Log.w(TAG, "A notification reply failed", error)
                false
            }

        /** True once the reply's turn ended; [onDispatch] runs when the agent may start to have it. */
        private suspend fun sendThroughChat(
            target: ChatDeepLinkTarget,
            record: QueuedPromptRecord,
            onDispatch: () -> Unit,
        ): Boolean {
            // The facade observes its connection for as long as its scope lives.
            val chatScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
            val facade = facades.create(chatScope, target.serverId, target.sessionId, target.cwd)
            val load =
                chatScope.async(start = CoroutineStart.LAZY) {
                    guarded {
                        facade.loadSession()
                        true
                    }
                }
            try {
                var sent: Boolean? = null
                while (sent == null) {
                    if (!facade.opensIdle(load)) return false
                    sent =
                        prompts.inSendLane(target.serverId, target.sessionId) {
                            // The chat's screen may have sent its own prompt while this waited for the lane.
                            val idle = idleOnceAttached(facade.connectionState.value, facade.sessionSnapshot.value)
                            if (idle == true) facade.dispatch(target, record, onDispatch) else null
                        }
                }
                return sent
            } finally {
                facade.clear()
                chatScope.cancel()
            }
        }

        /** Sends the reply unless a screen took it over; the send lasts the whole turn. */
        private suspend fun ChatSessionFacade.dispatch(
            target: ChatDeepLinkTarget,
            record: QueuedPromptRecord,
            onDispatch: () -> Unit,
        ): Boolean {
            if (!prompts.claim(target.serverId, target.sessionId, record)) return false
            onDispatch()
            val sent = sendMessage(record.text, emptyList(), emptyList(), record.clientId)
            return sent ||
                sessionSnapshot.value
                    ?.messages
                    .orEmpty()
                    .proveDelivered(record.clientId)
        }

        /** Whether the agent is idle, or null while the chat is not attached. */
        private fun idleOnceAttached(
            connection: ChatConnectionState,
            snapshot: ChatSessionSnapshot?,
        ): Boolean? =
            snapshot
                ?.takeIf { connection == ChatConnectionState.Connected && it.loadState == ChatLoadState.READY }
                ?.let { !it.turnRunning }

        /**
         * Starts [load] and waits out a running turn; false when the chat cannot be attached. Only
         * time without an attached chat counts toward the timeout: a turn may run for hours.
         */
        @OptIn(ExperimentalCoroutinesApi::class)
        private suspend fun ChatSessionFacade.opensIdle(load: Deferred<Boolean>): Boolean {
            val idle =
                combine(connectionState, sessionSnapshot, ::idleOnceAttached)
                    .distinctUntilChanged()
                    .transformLatest { idle ->
                        if (idle == null) delay(ATTACH_TIMEOUT_MS)
                        if (idle != false) emit(idle == true)
                    }
            // The load starts once its failure, which is not replayed, has a listener.
            val failed = loadFailed.onSubscription { load.start() }.map { false }
            val threw =
                flow {
                    // Joined first: awaiting a load cancelled from below would cancel this reply silently.
                    load.join()
                    if (load.isCancelled || !load.await()) emit(false)
                }
            return merge(idle, failed, threw, authentication.filterNotNull().map { false }).first()
        }
    }
