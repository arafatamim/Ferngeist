package com.tamimarafat.ferngeist

import android.app.Application
import android.util.Log
import androidx.compose.ui.ComposeUiFlags
import androidx.compose.ui.ExperimentalComposeUiApi
import com.tamimarafat.ferngeist.acp.bridge.catalog.project.ProjectCatalog
import com.tamimarafat.ferngeist.acp.bridge.hub.ChatConnectionHub
import com.tamimarafat.ferngeist.cleanup.TargetDataCleanup
import com.tamimarafat.ferngeist.notification.ChatNotifications
import com.tamimarafat.ferngeist.notification.NotificationReplySender
import com.tamimarafat.ferngeist.notification.ensureNotificationChannels
import com.tamimarafat.ferngeist.push.PushNotifier
import com.tamimarafat.ferngeist.push.PushRegistrar
import com.tamimarafat.ferngeist.service.ForegroundServiceController
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Application entry point that wires Hilt and manages foreground service lifecycle.
 *
 * Observes [ChatConnectionHub.anyConnected] to request the foreground service
 * start when any ACP manager is connected and reset the tracking flag (with a
 * delayed stop backstop) once none is active — connected, connecting, or waiting
 * out a reconnect backoff.
 *
 * A delayed [ForegroundServiceController.stop] backstop ensures the service is
 * torn down even if its internal observation coroutine died before self-stopping.
 */
@HiltAndroidApp
class FerngeistApplication : Application() {
    @Inject
    lateinit var chatConnectionHub: ChatConnectionHub

    @Inject
    lateinit var pushRegistrar: PushRegistrar

    @Inject
    lateinit var appForegroundState: AppForegroundState

    @Inject
    lateinit var projectCatalog: ProjectCatalog

    @Inject
    internal lateinit var chatNotifications: ChatNotifications

    @Inject
    internal lateinit var pushNotifier: PushNotifier

    @Inject
    internal lateinit var targetDataCleanup: TargetDataCleanup

    @Inject
    internal lateinit var replySender: NotificationReplySender

    private val appScope = newAppScope()
    private var serviceStopBackstop: Job? = null

    companion object {
        private const val SERVICE_STOP_BACKSTOP_MS = 10_000L
    }

    @OptIn(ExperimentalComposeUiApi::class)
    override fun onCreate() {
        ComposeUiFlags.isMediaQueryIntegrationEnabled = true
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            Log.e("FerngeistCrash", "Uncaught exception on thread=${thread.name}", throwable)
            previous?.uncaughtException(thread, throwable)
        }

        // Track app foreground state so the messaging service can suppress pushes for the
        // session the user is already watching. Registered here on the main thread.
        appForegroundState.start()

        // Push notifications: create the channels and keep every paired gateway subscribed.
        // Registration waits for a UnifiedPush distributor, which MainActivity picks.
        ensureNotificationChannels(this)
        pushRegistrar.start()
        chatNotifications.start(appScope)
        pushNotifier.start(appScope)

        // The stop backstop keys on anyActive and replies in flight, not anyConnected, and is cancelled when
        // the connection comes back. Keyed on a drop, it stopped the service 10s after
        // any blip even once reconnected — and a backgrounded app may not start it again.
        //
        // Starting is idempotent, so it is asked for on every change rather than tracked
        // with a "running" flag: a start refused while backgrounded (Android 12+), or a
        // service stopped from its notification, left that flag set and the service was
        // never started again, so the process froze with its sockets open. Coming back to
        // the foreground counts as a change, which is when a refused start can succeed.
        appScope.launch {
            combine(
                chatConnectionHub.anyConnected,
                combine(chatConnectionHub.anyActive, replySender.busy, Boolean::or),
                appForegroundState.isForeground,
                ::Triple,
            ).collect { (anyConnected, active, _) ->
                if (anyConnected) {
                    ForegroundServiceController.start(this@FerngeistApplication)
                }
                serviceStopBackstop?.cancel()
                if (!active) {
                    serviceStopBackstop =
                        appScope.launch {
                            delay(SERVICE_STOP_BACKSTOP_MS)
                            ForegroundServiceController.stop(this@FerngeistApplication)
                        }
                }
            }
        }
        // Main: the hub's chat table is confined to the main thread.
        appScope.launch(Dispatchers.Main) {
            appForegroundState.isForeground.collect { foreground ->
                if (foreground) chatConnectionHub.probeConnections()
            }
        }
        appScope.launch(Dispatchers.Main) { targetDataCleanup.observe() }
        refreshProjectsWhenVisible()
    }

    // Chats started on the PC reach the home on these edges: foreground, or network regained while in it.
    private fun refreshProjectsWhenVisible() {
        appScope.launch {
            combine(appForegroundState.isForeground, chatConnectionHub.networkAvailable, Boolean::and)
                .distinctUntilChanged()
                .collectLatest { visibleAndOnline ->
                    if (visibleAndOnline) {
                        projectCatalog.refresh()
                        projectCatalog.streamTurns()
                    }
                }
        }
    }

    override fun onTerminate() {
        appScope.cancel()
        super.onTerminate()
    }

    // The scope is built at construction, before Hilt injects fields, so its dispatcher is a default argument.
    private fun newAppScope(dispatcher: CoroutineDispatcher = Dispatchers.Default) =
        CoroutineScope(SupervisorJob() + dispatcher)
}
