package com.tamimarafat.ferngeist.feature.chat.queue

import com.tamimarafat.ferngeist.core.model.QueuedPromptRecord
import com.tamimarafat.ferngeist.core.model.chatIdFor
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Decides who may send a chat's queued prompts: its open screen or the notification reply sender.
 *
 * Every stored prompt has one owner. A reply is its sender's from [hold] until a screen takes it
 * with [restore]; everything else stored is the screen's. Whoever sends does so [inSendLane].
 */
@Singleton
class ChatPromptArbiter
    @Inject
    constructor(
        private val store: PendingPromptStore,
    ) {
        /** Client ids of the replies still owned by the reply sender. */
        private val held = mutableSetOf<String>()

        /** Makes each ownership change one step with the store access it goes with. */
        private val mutex = Mutex()

        // Never pruned: one idle mutex per chat sent to in this process.
        private val lanes = ConcurrentHashMap<String, Mutex>()

        /** Stores a reply as its sender's own. It is the sender's even when storing it throws. */
        suspend fun hold(
            serverId: String,
            sessionId: String,
            record: QueuedPromptRecord,
        ) = mutex.withLock {
            held += record.clientId
            store.put(serverId, sessionId, record)
        }

        /** Marks a held reply dispatched; false, writing nothing, when a screen has taken it. */
        suspend fun claim(
            serverId: String,
            sessionId: String,
            record: QueuedPromptRecord,
        ): Boolean =
            mutex.withLock {
                val owned = record.clientId in held
                if (owned) store.put(serverId, sessionId, record.copy(dispatched = true))
                owned
            }

        /** True while the reply is its sender's, so its failure is the sender's to report. */
        suspend fun holds(clientId: String): Boolean = mutex.withLock { clientId in held }

        /** Forgets a reply its sender delivered. */
        suspend fun release(
            serverId: String,
            sessionId: String,
            clientId: String,
        ) = mutex.withLock {
            held -= clientId
            store.remove(serverId, sessionId, clientId)
        }

        /** The chat's stored prompts, all the calling screen's from here on. */
        suspend fun restore(
            serverId: String,
            sessionId: String,
        ): List<QueuedPromptRecord> =
            mutex.withLock {
                store.restore(serverId, sessionId).onEach { held -= it.clientId }
            }

        /** Replaces the screen's stored prompts, keeping the held replies it does not know about. */
        suspend fun save(
            serverId: String,
            sessionId: String,
            records: List<QueuedPromptRecord>,
        ) = mutex.withLock {
            val kept =
                if (held.isEmpty()) emptyList() else store.restore(serverId, sessionId).filter { it.clientId in held }
            store.save(serverId, sessionId, records + kept)
        }

        /**
         * Runs [send] while nobody else sends to the chat. A send lasts its whole turn, so check
         * again inside that the agent is idle, and never wait inside for it to become so.
         */
        suspend fun <T> inSendLane(
            serverId: String,
            sessionId: String,
            send: suspend () -> T,
        ): T = lanes.getOrPut(chatIdFor(serverId, sessionId)) { Mutex() }.withLock { send() }
    }
