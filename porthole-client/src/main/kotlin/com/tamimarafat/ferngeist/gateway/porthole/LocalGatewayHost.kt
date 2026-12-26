package com.tamimarafat.ferngeist.gateway.porthole

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/** Porthole only ships arm64 code, so anywhere else setup could never finish. */
fun supportsLocalGateway(): Boolean = Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a"

/** Opens Porthole itself, or null when it is not installed. */
fun portholeLaunchIntent(context: Context): Intent? = context.packageManager.getLaunchIntentForPackage(PORTHOLE_PACKAGE)

/** Runs the gateway in Ferngeist's own Porthole workspace on this phone. */
interface LocalGatewayHost {
    fun isPortholeInstalled(): Boolean

    /** Asks for the workspace; the user allows or refuses it in Porthole. */
    suspend fun requestAccess(): LocalHostResult

    /** True while Porthole keeps the gateway command running, a restart backoff included; null when it did not say. */
    suspend fun isGatewayKept(): Boolean?

    /**
     * Installs or updates the gateway and waits for it; safe to repeat, also while one still runs.
     * [onPart] hears which part is being installed, from any thread and possibly repeatedly.
     */
    suspend fun installGateway(onPart: (GatewayInstallPart) -> Unit): LocalHostResult

    /** Replaces any running gateway with one whose admin listener accepts [adminToken]. */
    suspend fun startGateway(adminToken: String): LocalHostResult

    /**
     * Stops the gateway for good. The workspace and its files stay. False when Porthole still keeps
     * it, or did not say.
     */
    suspend fun stopGateway(): Boolean
}

sealed interface LocalHostResult {
    data object Done : LocalHostResult

    /** The user has to act in Porthole or Android settings: launch [intent], then call again. */
    data class NeedsUser(
        val intent: PendingIntent,
    ) : LocalHostResult

    data class Failed(
        val reason: LocalHostFailure,
        /** The end of the failed command's output. */
        val detail: String? = null,
    ) : LocalHostResult
}

enum class LocalHostFailure {
    /** The user detached or deleted the workspace. */
    ACCESS_LOST,

    /** Porthole is missing, too old, or did not answer. */
    UNAVAILABLE,
    BUSY,
    COMMAND_FAILED,
}
