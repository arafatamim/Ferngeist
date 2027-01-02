package com.tamimarafat.ferngeist.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.tamimarafat.ferngeist.AppForegroundState
import com.tamimarafat.ferngeist.R
import com.tamimarafat.ferngeist.acp.bridge.hub.ChatConnectionHub
import com.tamimarafat.ferngeist.core.model.ChatPresence
import com.tamimarafat.ferngeist.core.model.repository.ChatCatalog
import com.tamimarafat.ferngeist.core.model.repository.LaunchableTargetRepository
import com.tamimarafat.ferngeist.notification.ChatNotifications
import com.tamimarafat.ferngeist.notification.NotificationReplySender
import com.tamimarafat.ferngeist.notification.chatPendingIntent
import com.tamimarafat.ferngeist.notification.notificationReply
import com.tamimarafat.ferngeist.notification.toChatDeepLinkTarget
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Foreground service that owns the persistent connection notification.
 *
 * Lifecycle is driven by [ChatConnectionHub.anyActive]: while any ACP manager
 * in the process is connected or mid-connect the service keeps running, and
 * when the aggregate goes fully idle it self-stops. Keying on anyActive rather
 * than anyConnected keeps the service alive through Connecting windows, so a
 * transient reconnect never tears the notification down between attempts. The
 * service no longer owns a private
 * [com.tamimarafat.ferngeist.acp.bridge.connection.AcpConnection]
 * (per-instance managers are owned by their screens); it observes the hub, whose
 * [ChatConnectionHub.tapTarget] also supplies the notification's deep-link target.
 *
 * Notification text is minimal: the aggregate has no single agent name or
 * failure detail, so the notification renders the generic connected/connecting/
 * disconnected titles without inventing new copy. The Stop action hangs up every
 * transport, not just the service: stopping only the service left the sockets open,
 * and the application restarted it on the next connection change.
 */
@AndroidEntryPoint
class FerngeistForegroundService : Service() {
    companion object {
        const val CHANNEL_ID = "ferngeist_connection"
        const val NOTIFICATION_ID = 1
        const val ACTION_START = "com.tamimarafat.ferngeist.ACTION_START_FOREGROUND"
        const val ACTION_STOP = "com.tamimarafat.ferngeist.ACTION_STOP_FOREGROUND"

        // Separate from ACTION_STOP so the application's stop backstop never hangs anything up.
        const val ACTION_DISCONNECT_ALL = "com.tamimarafat.ferngeist.ACTION_DISCONNECT_ALL"
        const val ERROR_NOTIFICATION_ID = 2

        // Sent by the live update's delete intent when the user swipes the promotion away.
        const val ACTION_LIVE_DISMISSED = "com.tamimarafat.ferngeist.ACTION_LIVE_DISMISSED"

        // A reply typed on a notification card; see notificationReply.
        const val ACTION_REPLY = "com.tamimarafat.ferngeist.ACTION_REPLY"
    }

    @Inject
    lateinit var chatConnectionHub: ChatConnectionHub

    @Inject
    lateinit var launchableTargetRepository: LaunchableTargetRepository

    @Inject
    lateinit var appForegroundState: AppForegroundState

    @Inject
    lateinit var chatCatalog: ChatCatalog

    @Inject
    internal lateinit var chatNotifications: ChatNotifications

    @Inject
    internal lateinit var replySender: NotificationReplySender

    private lateinit var liveUpdate: LiveUpdateNotifier

    // Comma-separated names of the connected agents; empty until resolved.
    private var connectedAgentNames = ""

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var observationJob: Job? = null
    private var isStarted = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        liveUpdate =
            LiveUpdateNotifier(
                context = this,
                hub = chatConnectionHub,
                foregroundState = appForegroundState,
                targets = launchableTargetRepository,
                catalog = chatCatalog,
                chatNotifications = chatNotifications,
            )
        liveUpdate.start(scope)
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent?.action == ACTION_LIVE_DISMISSED) {
            liveUpdate.onDismissed()
            if (!isStarted) stopSelf()
            return if (isStarted) START_STICKY else START_NOT_STICKY
        }
        if (handleTerminalAction(intent)) return START_NOT_STICKY

        // startForeground() MUST happen unconditionally within 5 s of
        // startForegroundService(), regardless of connection state.
        ensureForegroundStarted()
        if (intent?.action == ACTION_REPLY) notificationReply(intent)?.let(replySender::send)

        // Now safe to check state — startForeground() already called.
        // Any manager connected or connecting, or a reply on its way out, warrants continued
        // observation. A fully idle process self-stops.
        if (!chatConnectionHub.anyActive.value && !replySender.busy.value) {
            stopSelf()
            return START_NOT_STICKY
        }

        observeConnectionState()
        return START_STICKY
    }

    /**
     * Handles ACTION_STOP and ACTION_DISCONNECT_ALL immediately.
     * Returns true if the intent was a terminal action (and should return
     * START_NOT_STICKY), false otherwise.
     */
    private fun handleTerminalAction(intent: Intent?): Boolean {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
            }

            ACTION_DISCONNECT_ALL -> {
                chatConnectionHub.disconnectAll()
                stopSelf()
            }

            else -> {
                return false
            }
        }
        return true
    }

    /**
     * Calls startForeground() for every start request, building the notification
     * from the current aggregate state: each startForegroundService() must be
     * answered, including the repeat requests the application sends while the
     * service already runs. Clears any lingering error notification from a
     * previous run.
     */
    private fun ensureForegroundStarted() {
        isStarted = true
        val notification = buildNotification(chatConnectionHub.anyConnected.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        getSystemService(NotificationManager::class.java)
            .cancel(ERROR_NOTIFICATION_ID)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        liveUpdate.stop()
        observationJob?.cancel()
        scope.cancel()
        isStarted = false
        super.onDestroy()
    }

    private fun observeConnectionState() {
        observationJob?.cancel()
        observationJob =
            scope.launch {
                launch { stopWhenIdle() }
                launch { observeConnectionCard() }
            }
    }

    private suspend fun stopWhenIdle() {
        // Stop only when the aggregate is fully idle — no manager
        // Connected or Connecting, and no reply in flight. Connecting
        // windows (transient reconnects) keep the service alive.
        combine(chatConnectionHub.anyActive, replySender.busy, Boolean::or)
            .collect { active ->
                if (!isStarted) return@collect
                if (!active) stopSelf()
            }
    }

    private suspend fun observeConnectionCard() {
        val names =
            chatConnectionHub.warmServers
                .combine(launchableTargetRepository.getTargets()) { ids, targets ->
                    targets
                        .filter { it.id in ids }
                        .map { it.name }
                        .distinct()
                        .joinToString(", ")
                }.distinctUntilChanged()
        // Follow the focused chat (or most recently focused pooled chat after back-out). The
        // title tracks actual connectivity, not the connecting window that keeps the service alive.
        combine(chatConnectionHub.anyConnected, names, chatConnectionHub.tapTarget, ::Triple)
            .collect { (connected, names, target) ->
                connectedAgentNames = names
                if (isStarted) {
                    getSystemService(NotificationManager::class.java)
                        .notify(NOTIFICATION_ID, buildNotification(connected, target))
                }
            }
    }

    private fun buildNotification(
        anyConnected: Boolean,
        target: ChatPresence? = chatConnectionHub.tapTarget.value,
    ): Notification {
        val (title, text) =
            if (anyConnected) {
                getString(R.string.notification_connected_title) to
                    getString(
                        R.string.notification_connected_text,
                        connectedAgentNames.ifEmpty { getString(R.string.notification_agent_fallback) },
                    )
            } else {
                getString(R.string.notification_disconnected_title) to
                    getString(R.string.notification_disconnected_text)
            }

        // Room resolves the title on open; a pooled chat may also lack a working directory.
        val contentIntent = chatPendingIntent(this, target?.toChatDeepLinkTarget(), "connection")

        val stopIntent =
            PendingIntent.getService(
                this,
                0,
                Intent(this, FerngeistForegroundService::class.java).apply {
                    action = ACTION_DISCONNECT_ALL
                },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        return NotificationCompat
            .Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setContentIntent(contentIntent)
            .addAction(
                R.drawable.ic_stop_solid,
                getString(R.string.notification_action_stop),
                stopIntent,
            ).setSilent(true)
            .build()
    }

    private fun createNotificationChannel() {
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notification_channel_description)
                setShowBadge(false)
            }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }
}
