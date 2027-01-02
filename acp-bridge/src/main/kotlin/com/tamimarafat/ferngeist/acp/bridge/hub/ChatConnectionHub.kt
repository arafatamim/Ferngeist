package com.tamimarafat.ferngeist.acp.bridge.hub

import com.agentclientprotocol.annotations.UnstableApi
import com.agentclientprotocol.model.PlanEntry
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpConnection
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpConnectionConfig
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpConnectionState
import com.tamimarafat.ferngeist.acp.bridge.connection.AcpNetwork
import com.tamimarafat.ferngeist.acp.bridge.connection.gateway.GatewaySessionResumeRejectedException
import com.tamimarafat.ferngeist.acp.bridge.session.SessionRuntime
import com.tamimarafat.ferngeist.acp.bridge.session.SessionSnapshot
import com.tamimarafat.ferngeist.core.model.AssistantSegment
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.ChatPresence
import com.tamimarafat.ferngeist.core.model.LiveTurn
import com.tamimarafat.ferngeist.core.model.NEW_SESSION_ARG
import com.tamimarafat.ferngeist.core.model.SessionHintProvider
import com.tamimarafat.ferngeist.core.model.TurnStatus
import com.tamimarafat.ferngeist.core.model.chatIdFor
import com.tamimarafat.ferngeist.gateway.GatewayRepository
import com.tamimarafat.ferngeist.gateway.GatewayRequestException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.ComparableTimeMark

/** Gateway endpoint triple needed for session-scoped REST calls (close, capacity). */
data class GatewayEndpoint(
    val scheme: String,
    val host: String,
    val credential: String,
)

/**
 * The gateway no longer knows the session it is asked to resume: its own restart
 * dropped it, or the runtime failed. A fresh connect is the only way forward.
 */
private const val GATEWAY_SESSION_GONE_STATUS = 400

/**
 * The gateway no longer knows the session id it is asked to delete — the
 * recorded lease pointer is stale (restart/reap) and safe to drop.
 */
private const val GATEWAY_NOT_FOUND_STATUS = 404

/**
 * [ChatConnectionHub] tuning: how many chats stay hot, how many gateway sessions
 * this device may lease, how many chats keep their state in memory, the clock the
 * entry table ranks focus with, and the dispatcher its I/O runs on.
 */
data class HubLimits(
    val maxHotConnections: Int = 3,
    val maxGatewaySessionsPerDevice: Int = 5,
    val clock: () -> Long = System::currentTimeMillis,
    val maxRetainedChats: Int = 20,
    val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
)

/**
 * Single owner of every ACP manager lifetime *and* chat presence in the process.
 *
 * Chat managers are created via [acquireChatManager] (tracked as pending until
 * [register] promotes them into a hot entry) and torn down only here — evict,
 * explicit close, and abandon all call the manager's single [AcpConnection.release]
 * (disconnect-then-close, paired inside the manager), so callers can never
 * half-release a transport. Browser (listing) managers are created via
 * [createBrowserManager] and auto-released with their owner scope.
 *
 * Presence: each hot entry is keyed by the canonical [chatIdFor] composite and records
 * transport facts plus whether its chat screen is open and the cwd it was
 * opened with. Entries exist while screen-open or transport-attached; recency
 * bumps only on screen open or fresh-entry creation — never on transport
 * re-attach — so reconnects cannot re-rank the chat the user is viewing.
 * [onScreenChat] is the most recently focused screen-open chat, [tapTarget]
 * falls back to the most recently focused pooled (transport-only) chat so a
 * notification tap returns to a chat after back-out, and [warmServers] /
 * [connectedSessionIds] / [warmManagerFor] expose the connected subset.
 *
 * [anyConnected] and [anyActive] aggregate over every tracked manager so
 * process-wide observers (foreground service, battery gate) react to any
 * connection. Registrations are rare, so the aggregate recombines on a revision
 * bump via [flatMapLatest], discarding the previous combination each time.
 *
 * Session listing, listing auth, close/delete and gateway-lease reconcile live in
 * [com.tamimarafat.ferngeist.acp.bridge.catalog.SessionCatalog], which reaches in
 * here only for transports ([createBrowserManager]), presence and tracked-chat
 * teardown ([close]) — the hub owns pooling and presence, nothing else.
 *
 * Carries more functions than detekt's TooManyFunctions budget: the presence
 * surface is deliberately many small single-purpose operations so callers get
 * role-shaped entry points (screen-open, pooled tap target, aggregates), and
 * the count grew with the presence merge. Suppressed rather than merged.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("TooManyFunctions")
class ChatConnectionHub(
    private val network: AcpNetwork,
    private val gatewayRepository: GatewayRepository,
    private val scope: CoroutineScope,
    private val limits: HubLimits = HubLimits(),
    /** Saves each tracked chat's state so it draws at once after process death; null keeps none. */
    private val persistence: HubPersistence? = null,
    /** Passed to each [AcpConnection]; null sends no hint. */
    private val hintProvider: SessionHintProvider? = null,
) : ChatConnectionSurface {
    private data class Entry(
        val chatId: String,
        val serverId: String,
        val sessionId: String,
        val gatewaySessionId: String?,
        val gatewaySourceId: String,
        val agentId: String,
        val isConnected: () -> Boolean,
        val isStreaming: () -> Boolean,
        val manager: AcpConnection?,
        // The chat's live state, which the [liveTurns] observation follows; null until a bridge attaches.
        val attachment: SnapshotAttachment? = null,
        var lastFocusedMs: Long,
        // Open screens, counted rather than flagged: a fast A→B→A switch builds the new
        // A screen before the old one's teardown closes it, and a flag would end up closed.
        val openScreens: Int,
        val cwd: String,
        // Restored from the saved open-chat list: tracked like a pooled entry even with no
        // transport, so leaving its screen (say, opened offline) does not drop it.
        val restored: Boolean = false,
    )

    /** A chat manager still opening; [holders] facades took it, and the last to [abandon] it releases it. */
    private class PendingManager(
        val manager: AcpConnection,
        val chatId: String?,
    ) {
        var holders = 1
    }

    private class SnapshotAttachment(
        val flow: StateFlow<SessionSnapshot>,
        val generation: Long,
        val initialSequence: Long,
    ) {
        val wallTimes = mutableMapOf<ComparableTimeMark, Long>()
    }

    private var attachmentGeneration = 0L

    private fun StateFlow<SessionSnapshot>.attach(): SnapshotAttachment =
        SnapshotAttachment(this, ++attachmentGeneration, value.turnCompletionSequence)

    private val Entry.screenOpen: Boolean get() = openScreens > 0

    private val entries = LinkedHashMap<String, Entry>()
    private val runtimes =
        ChatRuntimes(persistence?.chatStates, limits.maxRetainedChats, limits.ioDispatcher, persistence?.blobCache) {
            it in
                entries
        }
    private val pendingManagers = CopyOnWriteArrayList<PendingManager>()
    private val browserManagers = CopyOnWriteArrayList<AcpConnection>()
    private val revision = MutableStateFlow(0L)

    /**
     * Mints a fresh attachToken for a gateway session on the transport's behalf — the
     * one gateway call a transport makes, so the managers take this instead of the
     * repository. A resurrected session on reconnect needs a token minted now, not the
     * one the handoff carried.
     *
     * Internal, not private: the 400 mapping is the one behaviour here worth a test.
     */
    internal val resumeAttachToken: suspend (
        gateway: AcpConnectionConfig.Gateway,
        session: AcpConnectionConfig.ResumeInfo,
    ) -> String = { gateway, session ->
        try {
            gatewayRepository
                .resumeSession(
                    scheme = gateway.scheme,
                    host = gateway.host,
                    gatewayCredential = gateway.gatewayCredential,
                    sessionId = session.sessionId,
                ).attachToken
        } catch (error: GatewayRequestException) {
            // 400 means the gateway no longer knows the session (its own restart, or a
            // runtime that failed): no amount of retrying brings it back, so the
            // transport must stop reconnecting and the chat must start a fresh connect.
            // Every other status stays the transport's own failure.
            if (error.statusCode != GATEWAY_SESSION_GONE_STATUS) throw error
            throw GatewaySessionResumeRejectedException(error.message, error)
        }
    }

    // Presence is in memory; only the entry table behind it is saved (see [restoreOpenChats]),
    // so after process death the chats come back cold and presence rebuilds as screens open.
    private val _tapTarget = MutableStateFlow<ChatPresence?>(null)
    private val _onScreenChat = MutableStateFlow<ChatPresence?>(null)

    /**
     * Notification tap target: the most recently focused screen-open chat, else
     * the most recently focused pooled (transport-only) chat so a backgrounded
     * connection still deep-links back into the chat the user left. Null only
     * when the hub tracks no chats.
     *
     * ponytail: per-chat streaming notification heads and push-opened chats
     * without a screen fit as future internal Entry fields when a consumer
     * needs them.
     */
    val tapTarget: StateFlow<ChatPresence?> = _tapTarget.asStateFlow()

    /** Most recently focused screen-open chat, or null when no chat screen is open. */
    val onScreenChat: StateFlow<ChatPresence?> = _onScreenChat.asStateFlow()

    private val screenChatIds = MutableStateFlow<Set<String>>(emptySet())
    val openChatIds: StateFlow<Set<String>> = screenChatIds.asStateFlow()

    /**
     * Server ids holding at least one tracked entry whose manager is connected.
     * Combines each entry manager's live [AcpConnectionState] flow, so warm
     * presence updates the moment a manager connects or disconnects on its own —
     * no explicit [refresh] required.
     */
    val warmServers: StateFlow<Set<String>> =
        connectedManagerValues(filter = { true }, select = { it.serverId })
            .stateIn(scope, SharingStarted.Eagerly, emptySet())

    private val _connectedChatIds = MutableStateFlow<Set<String>>(emptySet())
    val connectedChatIds: StateFlow<Set<String>> = _connectedChatIds.asStateFlow()

    private val _trackedChatIds = MutableStateFlow<Set<String>>(emptySet())
    val trackedChatIds: StateFlow<Set<String>> = _trackedChatIds.asStateFlow()

    private val saveJobs = HashMap<String, Job>()
    private val idleDisconnect = persistence?.let { IdleDisconnect(it.appInForeground) }

    // The launchable targets last seen, once seen; see [retainServers].
    @Volatile private var retainedServers: Set<String>? = null

    init {
        scope.launch {
            connectedManagerValues(filter = { true }, select = { it.chatId }).collect {
                _connectedChatIds.value = it
            }
        }
        persistence?.let {
            scope.launch {
                it.chatStates.prune()
                it.restoreOpenChats(::restoreEntries)
            }
        }
    }

    /**
     * Brings back the chats tracked before process death as cold entries (no transport), so the
     * switcher, tap target and active-chats count read the same.
     */
    private fun restoreEntries(saved: List<OpenChat>) {
        saved.filter { chat -> retainedServers?.contains(chat.serverId) != false }.forEach { chat ->
            val _ =
                entries.getOrPut(chatIdFor(chat.serverId, chat.sessionId)) {
                    coldEntry(chat.serverId, chat.sessionId, chat.cwd, chat.lastFocusedMs, openScreens = 0)
                        .copy(restored = true)
                }
        }
        republish()
    }

    private fun coldEntry(
        serverId: String,
        sessionId: String,
        cwd: String,
        lastFocusedMs: Long,
        openScreens: Int,
    ) = Entry(
        chatId = chatIdFor(serverId, sessionId),
        serverId = serverId,
        sessionId = sessionId,
        gatewaySessionId = null,
        gatewaySourceId = "",
        agentId = "",
        isConnected = { false },
        isStreaming = { false },
        manager = null,
        lastFocusedMs = lastFocusedMs,
        openScreens = openScreens,
        cwd = cwd,
    )

    /** Network availability, so a feature can re-run work that failed while the device was offline. */
    val networkAvailable: Flow<Boolean> get() = network.connectivity.isConnected

    /** True when any tracked manager is currently connected. */
    val anyConnected: StateFlow<Boolean> =
        revision
            .flatMapLatest {
                val managers = allManagers()
                if (managers.isEmpty()) {
                    flowOf(false)
                } else {
                    combine(managers.map { manager -> manager.connectionState }) { states ->
                        states.any { it is AcpConnectionState.Connected }
                    }
                }
            }.stateIn(scope, SharingStarted.Eagerly, false)

    /**
     * True when any tracked manager is connected, mid-connect, or waiting out a
     * reconnect backoff. The backoff counts: it reads Disconnected/Failed, and
     * treating it as idle stopped the foreground service on every background
     * blip — the cached process was then frozen and never reconnected.
     */
    val anyActive: StateFlow<Boolean> =
        revision
            .flatMapLatest {
                val managers = allManagers()
                if (managers.isEmpty()) {
                    flowOf(false)
                } else {
                    combine(
                        managers.map { manager ->
                            combine(manager.connectionState, manager.reconnectPending) { state, reconnecting ->
                                reconnecting ||
                                    state is AcpConnectionState.Connected ||
                                    state is AcpConnectionState.Connecting
                            }
                        },
                    ) { active -> active.any { it } }
                }
            }.stateIn(scope, SharingStarted.Eagerly, false)

    /**
     * Every chat with an attached turn snapshot, including unknown states so notification
     * consumers can tell a request ending without an outcome from losing the snapshot.
     *
     * Derived from each entry's live [SessionSnapshot] (the same flow the facade publishes), so
     * it follows streaming, plans and permission prompts without polling. Anchor each monotonic
     * mark to wall time once so streaming content cannot change an existing turn's timestamps.
     */
    val liveTurns: StateFlow<List<LiveTurn>> =
        revision
            .flatMapLatest {
                val observed =
                    entries.values
                        .mapNotNull { entry -> entry.attachment?.let { attachment -> entry to attachment.flow } }
                if (observed.isEmpty()) {
                    flowOf(emptyList())
                } else {
                    combine(observed.map { pair -> pair.second }) { snapshots ->
                        observed.mapIndexed { index, pair -> pair.first.toLiveTurn(snapshots[index]) }
                    }
                }
            }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Pings every connected transport so one whose peer vanished while backgrounded fails now. */
    fun probeConnections() {
        allManagers().forEach { it.probeConnection() }
    }

    /**
     * Hangs up every transport and cancels its reconnect, so [anyActive] goes idle and
     * nothing restarts the foreground service. Entries stay, so an open chat can reconnect.
     */
    fun disconnectAll() {
        allManagers().forEach { it.disconnect() }
    }

    override fun chatManagerFor(
        serverId: String,
        sessionId: String,
    ): AcpConnection {
        // Every new chat has the sentinel id, so none of them may share a connection.
        if (sessionId == NEW_SESSION_ARG) return acquireChatManager(serverId)
        val chatId = chatIdFor(serverId, sessionId)
        managerFor(chatId)?.let { return it }
        val opening = pendingManagers.find { it.chatId == chatId } ?: return acquireChatManager(serverId, chatId)
        opening.holders++
        return opening.manager
    }

    /**
     * Creates an app-scoped chat manager, tracked as pending until [register]
     * promotes it into a hot entry. A spawn that fails before attach stays
     * tracked (visible in the aggregates) until [abandon] releases it.
     */
    fun acquireChatManager(
        serverId: String,
        chatId: String? = null,
    ): AcpConnection =
        AcpConnection(network, resumeAttachToken, scope, hintProvider = hintProvider) {
            runtimeFor(serverId, it)
        }.also { manager ->
            pendingManagers += PendingManager(manager, chatId)
            revision.value += 1
        }

    /**
     * Gives up an [acquireChatManager] manager that never registered (failed
     * spawn, cleared screen). No-op for managers already promoted into entries.
     */
    override fun abandon(manager: AcpConnection) {
        val pending = pendingManagers.find { it.manager === manager } ?: return
        if (--pending.holders > 0) return
        pendingManagers.remove(pending)
        revision.value += 1
        manager.release()
    }

    /**
     * Creates a browser (listing) manager owned by [ownerScope]: untracked and
     * torn down when the scope completes.
     */
    fun createBrowserManager(ownerScope: CoroutineScope): AcpConnection =
        AcpConnection(network, resumeAttachToken, ownerScope, hintProvider = hintProvider).also { manager ->
            browserManagers.addIfAbsent(manager)
            revision.value += 1
            ownerScope.coroutineContext[Job]?.invokeOnCompletion {
                if (browserManagers.remove(manager)) {
                    revision.value += 1
                }
                hangUpBrowserTransport(manager, release = true)
            }
        }

    /**
     * Number of tracked entries plus pending and browser managers — test
     * visibility for lifecycle assertions.
     */
    fun trackedCount(): Int = entries.size + pendingManagers.size + browserManagers.size

    /**
     * Registers (or re-attaches the transport of) a chat connection. Returns the
     * stable chat id.
     *
     * At capacity, pooled idle entries are evicted first, least-recently-focused
     * first. When every entry is streaming or on screen the over-cap is
     * tolerated only up to the gateway's per-device session cap; past that point
     * new spawns fail and each extra entry leaks a transport, so the
     * least-recently-focused entry is evicted anyway (its turn is abandoned with
     * it).
     *
     * When the key already exists only transport facts are merged — recency is
     * never bumped, so reconnects/re-attaches cannot steal the screen head.
     * A fresh entry records the registration time as its recency.
     *
     * [manager] is the chat's connection, promoted from pending into the hot
     * entry. Eviction and explicit close tear it down here; callers never do.
     */
    override fun register(
        serverId: String,
        sessionId: String,
        registration: ChatRegistration,
    ): String {
        val chatId = chatIdFor(serverId, sessionId)
        registration.manager?.let { manager -> pendingManagers.removeAll { it.manager === manager } }
        val existing = entries[chatId]
        // A cold entry taking a transport needs room as much as a new one does.
        if (existing?.manager == null) makeRoomForEntry()
        if (existing != null) {
            entries[chatId] =
                existing.copy(
                    gatewaySessionId = registration.gatewaySessionId,
                    gatewaySourceId = registration.gatewaySourceId,
                    agentId = registration.agentId,
                    isConnected = registration.isConnected,
                    isStreaming = registration.isStreaming,
                    manager = registration.manager,
                    // A chat opened without its directory must not erase the known one.
                    cwd = registration.cwd.ifBlank { existing.cwd },
                    // A connecting registration can arrive before the bridge's session exists;
                    // keep the snapshot already attached rather than dropping it.
                    attachment =
                        registration.snapshot
                            ?.takeUnless { it === existing.attachment?.flow }
                            ?.attach() ?: existing.attachment,
                )
        } else {
            entries[chatId] = hotEntry(chatId, serverId, sessionId, registration)
        }
        startSaving(chatId, registration)
        republish()
        return chatId
    }

    /** A brand-new hot entry: the registration's transport facts, ranked as just registered. */
    private fun hotEntry(
        chatId: String,
        serverId: String,
        sessionId: String,
        registration: ChatRegistration,
    ) = Entry(
        chatId = chatId,
        serverId = serverId,
        sessionId = sessionId,
        gatewaySessionId = registration.gatewaySessionId,
        gatewaySourceId = registration.gatewaySourceId,
        agentId = registration.agentId,
        isConnected = registration.isConnected,
        isStreaming = registration.isStreaming,
        manager = registration.manager,
        attachment = registration.snapshot?.attach(),
        lastFocusedMs = limits.clock(),
        openScreens = 0,
        cwd = registration.cwd,
    )

    /**
     * The turn outlives its screen, so the hub keeps saving this chat, and watching it for
     * idleness, independently of any publisher. Losing the job stops its saved state, which a
     * post-kill rehydration reads.
     */
    private fun startSaving(
        chatId: String,
        registration: ChatRegistration,
    ) {
        saveJobs.remove(chatId)?.cancel()
        val snapshot = registration.snapshot ?: return
        saveJobs[chatId] =
            scope.launch {
                registration.manager?.let { manager ->
                    launch { idleDisconnect?.watch(manager, snapshot, screenChatIds.map { chatId in it }) }
                }
                persistence?.keepSaved(chatId, snapshot) { runtimes.stateWriter(chatId) }
            }
    }

    /**
     * Evicts entries until one more transport fits under the hot cap; see [register] for the
     * over-cap policy. Cold entries hold no transport, so they neither count nor go: evicting a
     * restored chat would drop it from the saved open-chats list for good.
     */
    private fun makeRoomForEntry() {
        while (true) {
            val victim = evictionVictim() ?: break
            removeAndEvict(victim.chatId)
        }
    }

    /** The entry to evict for one more transport, or null when it fits (or nothing may go). */
    private fun evictionVictim(): Entry? {
        val hot = entries.values.filter { it.manager != null }
        if (hot.size < limits.maxHotConnections) return null
        return hot
            .filter { !it.isStreaming() && !it.screenOpen }
            .minByOrNull { it.lastFocusedMs }
            // Every entry is streaming or on screen. Tolerate the over-cap while the pool
            // still fits the gateway's per-device session lease; past that point new spawns
            // fail and each extra entry leaks a transport, so evict the least-recently-focused
            // one (its turn is abandoned with it).
            ?: hot
                .takeIf { it.size >= limits.maxGatewaySessionsPerDevice }
                ?.minByOrNull { it.lastFocusedMs }
    }

    /** The live transport for a tracked chat, or null when untracked/cold. */
    fun managerFor(chatId: String): AcpConnection? = entries[chatId]?.manager

    override fun trackedSessionIds(): Set<String> = entries.values.mapTo(HashSet()) { it.sessionId }

    /** The runtime every connection of [sessionId]'s chat attaches to; see [ChatRuntimes]. */
    internal suspend fun runtimeFor(
        serverId: String,
        sessionId: String,
    ): SessionRuntime = runtimes.runtimeFor(chatIdFor(serverId, sessionId), sessionId)

    override suspend fun lastSnapshot(
        serverId: String,
        sessionId: String,
    ): SessionSnapshot? = runtimes.existing(chatIdFor(serverId, sessionId), sessionId)?.snapshot?.value

    /**
     * Records that the user opened [sessionId]'s chat screen, making it the
     * most recently focused screen-open entry. Returns false — and stores
     * nothing — for the [NEW_SESSION_ARG] create-on-arrival route, which is a
     * navigation placeholder, not a chat identity.
     *
     * ponytail: no event log (ChatActivityLog) yet — add one when a consumer
     * needs the full open/close timeline.
     */
    fun chatScreenOpened(
        serverId: String,
        sessionId: String,
        cwd: String,
    ): Boolean {
        if (sessionId == NEW_SESSION_ARG) return false
        val chatId = chatIdFor(serverId, sessionId)
        val existing = entries[chatId]
        if (existing != null) {
            entries[chatId] =
                existing.copy(
                    openScreens = existing.openScreens + 1,
                    cwd = cwd.ifBlank { existing.cwd },
                    lastFocusedMs = limits.clock(),
                )
        } else {
            entries[chatId] = coldEntry(serverId, sessionId, cwd, limits.clock(), openScreens = 1)
        }
        republish()
        return true
    }

    /**
     * Records that [sessionId]'s chat screen closed. A pooled (transport-
     * attached) or restored entry survives as the tap-target fallback; an entry
     * that only ever existed because its screen was open has no transport to
     * pool and its tracking ends here.
     */
    fun chatScreenClosed(
        serverId: String,
        sessionId: String,
    ) {
        val chatId = chatIdFor(serverId, sessionId)
        entries[chatId]?.let { existing ->
            val openScreens = (existing.openScreens - 1).coerceAtLeast(0)
            if (existing.manager == null && !existing.restored && openScreens == 0) {
                saveJobs.remove(chatId)?.cancel()
                entries.remove(chatId)
            } else {
                entries[chatId] = existing.copy(openScreens = openScreens)
            }
            republish()
        }
    }

    /** True when an entry exists for this server/session composite key. */
    fun isTracked(
        serverId: String,
        sessionId: String,
    ): Boolean = entries.containsKey(chatIdFor(serverId, sessionId))

    /** True when the hub-tracked entry for this server/session pair reports streaming. */
    fun isStreaming(
        serverId: String,
        sessionId: String,
    ): Boolean = entries[chatIdFor(serverId, sessionId)]?.isStreaming() == true

    /**
     * Drops a browser (listing) transport the catalog owns: untracked from the
     * aggregates and released exactly once.
     */
    internal fun releaseBrowserTransport(transport: AcpConnection) {
        if (browserManagers.remove(transport)) {
            revision.value += 1
        }
        hangUpBrowserTransport(transport, release = true)
    }

    /**
     * Hangs [transport] up ([release] also frees it) and DELETEs the gateway session
     * it was bound to. A gateway v2 connect launches a dedicated agent process, so a
     * listing or probe socket merely disconnected keeps it alive until the gateway's
     * reaper, counting against the per-device session limit.
     */
    fun hangUpBrowserTransport(
        transport: AcpConnection,
        release: Boolean = false,
    ) {
        // An explicit disconnect already ran this, so skip the repeat DELETE.
        val gateway =
            (transport.currentConnectionConfig() as? AcpConnectionConfig.Gateway)
                ?.takeIf { transport.connectionState.value != AcpConnectionState.Disconnected }
        if (release) transport.release() else transport.disconnect()
        gateway ?: return
        scope.launch(limits.ioDispatcher) {
            // Best-effort: the reaper still collects a session this misses.
            val _ =
                runCatching {
                    gatewayRepository.closeSession(
                        gateway.scheme,
                        gateway.host,
                        gateway.gatewayCredential,
                        gateway.resume.sessionId,
                    )
                }
        }
    }

    /** Any tracked chat manager for [serverId], connected or not; null when none is tracked. */
    internal fun trackedManagerFor(serverId: String): AcpConnection? =
        entries.values.firstOrNull { it.serverId == serverId }?.manager

    /**
     * Cold flow of connected session ids tracked on [serverId]. Combines each
     * entry manager's live connection state, so a manager connecting or
     * disconnecting re-emits on its own; the combination also rebuilds on every
     * entry-table change (register/evict/close) via the shared derivation.
     */
    fun connectedSessionIds(serverId: String): Flow<Set<String>> =
        connectedManagerValues(filter = { it.serverId == serverId }, select = { it.sessionId })

    /** First same-server tracked entry whose manager is connected, or null. */
    fun warmManagerFor(serverId: String): AcpConnection? =
        entries.values.firstOrNull { it.serverId == serverId && it.isConnectedNow() }?.manager

    /**
     * Recomputes screen presence ([tapTarget], [onScreenChat]) from the entry
     * table. Warm and aggregate observers follow manager connection states
     * directly, so this is only needed by callers that want an immediate
     * republish on transport changes (the chat facade calls it).
     */
    override fun refresh() {
        republish()
    }

    /**
     * Explicit close: DELETE the gateway session first (stops the agent
     * process), then tear down the local transport. Missing endpoint or
     * gateway session skips the remote call.
     */
    suspend fun close(
        chatId: String,
        endpoint: GatewayEndpoint? = null,
    ) {
        val saver = saveJobs.remove(chatId)?.also { it.cancel() }
        val entry = entries.remove(chatId)
        // Joined first: a save still writing would bring the deleted state back.
        saver?.join()
        runtimes.forget(chatId)
        if (entry == null) return
        try {
            val gatewaySessionId = entry.gatewaySessionId
            if (endpoint != null && gatewaySessionId != null) {
                gatewayRepository.closeSession(endpoint.scheme, endpoint.host, endpoint.credential, gatewaySessionId)
            }
        } finally {
            entry.manager?.let { it.release() }
            republish()
        }
    }

    /**
     * Drops the chats of every server not in [serverIds], whose agent or gateway is gone: tracked
     * ones close locally, since nothing is left to reattach to, and their saved states go. Open
     * chats restored later skip those servers too.
     */
    suspend fun retainServers(serverIds: Set<String>) {
        retainedServers = serverIds
        entries.values.filter { it.serverId !in serverIds }.forEach { close(it.chatId) }
        runtimes.retainServers(serverIds)
    }

    private fun allManagers(): List<AcpConnection> =
        entries.values.mapNotNullTo(mutableListOf()) { it.manager } +
            pendingManagers.map { it.manager } + browserManagers

    private fun removeAndEvict(chatId: String) {
        saveJobs.remove(chatId)?.cancel()
        val entry = entries.remove(chatId)
        if (entry != null) {
            entry.manager?.let { it.release() }
            republish()
        }
    }

    /** True when the entry's live manager reports Connected; entries without a transport are never connected. */
    private fun Entry.isConnectedNow(): Boolean = manager?.connectionState?.value is AcpConnectionState.Connected

    /**
     * Live connected-entry derivation shared by [warmServers], [connectedChatIds] and
     * [connectedSessionIds]. Follows the same shape as [anyConnected]: the
     * combination is rebuilt via [flatMapLatest] whenever [revision] bumps
     * (entry-table changes), and within a stable entry set it combines each
     * manager's [AcpConnectionState] flow, so it re-emits the moment a manager
     * connects or disconnects on its own.
     */
    private fun <T> connectedManagerValues(
        filter: (Entry) -> Boolean,
        select: (Entry) -> T,
    ): Flow<Set<T>> =
        revision.flatMapLatest {
            val managerEntries =
                entries.values
                    .filter(filter)
                    .mapNotNull { entry -> entry.manager?.let { entry to it } }
            if (managerEntries.isEmpty()) {
                flowOf(emptySet())
            } else {
                combine(managerEntries.map { pair -> pair.second.connectionState }) { states ->
                    buildSet {
                        managerEntries.zip(states.toList()).forEach { pair ->
                            val entry = pair.first.first
                            if (pair.second is AcpConnectionState.Connected) {
                                add(select(entry))
                            }
                        }
                    }
                }
            }
        }

    private fun Entry.toPresence(): ChatPresence =
        ChatPresence(
            serverId = serverId,
            sessionId = sessionId,
            cwd = cwd,
            // A screen-first entry has no gateway identity until the transport
            // attaches; "" would read as a mismatch, null reads as unknown.
            gatewaySourceId = gatewaySourceId.ifEmpty { null },
        )

    /** The entry's turn as notification material; unknown states have no outcome to report. */
    private fun Entry.toLiveTurn(snapshot: SessionSnapshot): LiveTurn {
        val status = snapshot.turnStatus
        val outcome = attachment?.outcomeId(snapshot)
        val started =
            snapshot.turnStatusSince.takeIf {
                status == TurnStatus.WORKING ||
                    status == TurnStatus.NEEDS_ATTENTION
            }
        val settled =
            snapshot.turnSettledAt.takeIf {
                snapshot.turnCompletionSequence > (attachment?.initialSequence ?: Long.MAX_VALUE)
            }
        attachment?.wallTimes?.keys?.retainAll(listOfNotNull(started, settled).toSet())
        return LiveTurn(
            presence = toPresence(),
            status = status,
            startedAtEpochMs = started?.let { attachment?.epochFor(it) },
            planEntries = snapshot.livePlanEntries(),
            activity = snapshot.liveActivity(),
            title = snapshot.title,
            startMark = started,
            outcomeId = outcome,
            completedAtEpochMs = settled?.let { attachment?.epochFor(it) },
        )
    }

    private fun SnapshotAttachment.epochFor(mark: ComparableTimeMark): Long =
        wallTimes.getOrPut(mark) { limits.clock() - mark.elapsedNow().inWholeMilliseconds }

    private fun SnapshotAttachment.outcomeId(snapshot: SessionSnapshot): LiveTurn.OutcomeId? =
        if ((snapshot.turnStatus == TurnStatus.FINISHED || snapshot.turnStatus == TurnStatus.ERROR) &&
            snapshot.turnCompletionSequence > initialSequence
        ) {
            LiveTurn.OutcomeId(generation, snapshot.turnCompletionSequence)
        } else {
            null
        }

    /** The plan in the turn's own bubble; a closed bubble's plan belongs to a turn that ended. */
    private fun SessionSnapshot.livePlanEntries(): List<PlanEntry> =
        liveBubble()
            ?.segments
            ?.lastOrNull { it.kind == AssistantSegment.Kind.PLAN }
            ?.planEntries
            .orEmpty()

    /** The agent's latest tool-call title, the most concrete "what is it doing" it publishes. */
    private fun SessionSnapshot.liveActivity(): String? =
        liveBubble()
            ?.segments
            ?.lastOrNull()
            ?.toolCall
            ?.title
            ?.takeIf { it.isNotBlank() }

    private fun SessionSnapshot.liveBubble(): ChatMessage? =
        messages.lastOrNull { it.role == ChatMessage.Role.ASSISTANT && it.isStreaming }

    /**
     * Reads one session's current title without writing the session table.
     *
     * Warm-transport only: the caller is an open chat, so an absent warm
     * transport means the chat is not connected and there is nothing to ask.
     * The agent may also be unable to list sessions, the request may fail, or
     * the session may be absent from the response — all read as null, because a
     * title the chat cannot resolve must never surface as a chat error.
     */
    @Suppress("TooGenericExceptionCaught")
    @OptIn(UnstableApi::class)
    override suspend fun resolveSessionTitle(
        serverId: String,
        sessionId: String,
        cwd: String?,
    ): String? {
        val warm = warmManagerFor(serverId) ?: return null
        val caps = warm.agentCapabilities.value
        if (caps != null && caps.sessionCapabilities.list == null) return null
        return try {
            val sessions = warm.listSessions(cwd = cwd)
            sessions.firstOrNull { it.id == sessionId }?.title?.takeIf { it.isNotBlank() }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            null
        }
    }

    /**
     * Closes [sessionId] on [serverId]: hub-tracked chats go through the
     * tracked close (REST DELETE + transport teardown); cold sessions close
     * the gateway session whose `acpSessionIds` lists [sessionId].
     *
     * Returns true when a tracked chat was closed or a gateway session was
     * deleted, false when nothing was left to close (no gateway session runs
     * it) so the caller can surface that instead of failing silently.
     */
    suspend fun closeSession(
        serverId: String,
        sessionId: String,
        endpoint: GatewayEndpoint,
    ): Boolean {
        val chatId = chatIdFor(serverId, sessionId)
        if (entries[chatId]?.gatewaySessionId != null) {
            // The gateway may already have forgotten the session (restart/reap): the
            // local transport is released either way, so that does not fail the close.
            ignoringNotFound { close(chatId, endpoint) }
            return true
        }
        // A chat restored after process death is tracked without its gateway session id: find
        // the gateway session that runs it first, so a failed listing leaves the chat tracked.
        val dropped = isTracked(serverId, sessionId)
        val gatewaySessionId =
            gatewayRepository
                .listGatewaySessions(endpoint.scheme, endpoint.host, endpoint.credential)
                .firstOrNull { sessionId in it.acpSessionIds }
                ?.sessionId
        close(chatId, endpoint)
        if (gatewaySessionId == null) return dropped
        // Reaped between the listing and the DELETE: nothing runs it any more.
        ignoringNotFound {
            gatewayRepository.closeSession(
                scheme = endpoint.scheme,
                host = endpoint.host,
                gatewayCredential = endpoint.credential,
                sessionId = gatewaySessionId,
            )
        }
        return true
    }

    private suspend fun ignoringNotFound(block: suspend () -> Unit) {
        try {
            block()
        } catch (error: GatewayRequestException) {
            if (error.statusCode != GATEWAY_NOT_FOUND_STATUS) throw error
        }
    }

    /**
     * Recomputes screen presence ([tapTarget], [onScreenChat]) from the entry
     * table (MRU by [Entry.lastFocusedMs]) and bumps the revision that the
     * manager-state observers ([anyConnected], [anyActive], [warmServers],
     * [connectedSessionIds]) rebuild their combinations on.
     */
    private fun republish() {
        _trackedChatIds.value = entries.keys.toSet()
        val ordered = entries.values.sortedByDescending { it.lastFocusedMs }
        screenChatIds.value = ordered.filter { it.screenOpen }.map { it.chatId }.toSet()
        val onScreen = ordered.firstOrNull { it.screenOpen }
        _onScreenChat.value = onScreen?.toPresence()
        _tapTarget.value = (onScreen ?: ordered.firstOrNull())?.toPresence()
        persistence?.track(ordered.map { OpenChat(it.serverId, it.sessionId, it.cwd, it.lastFocusedMs) })
        revision.value += 1
    }
}
