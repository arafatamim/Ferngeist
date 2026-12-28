package com.tamimarafat.ferngeist.gateway.porthole

import android.content.Context
import android.content.pm.PackageManager
import com.tamimarafat.ferngeist.core.model.LOCAL_GATEWAY_ADMIN_PORT
import com.tamimarafat.ferngeist.core.model.LOCAL_GATEWAY_PORT
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val POLL_INTERVAL = 500.milliseconds
private val STOP_TIMEOUT = 15.seconds

/** Covers a first install, packages included, on a slow connection. */
private val INSTALL_TIMEOUT = 30.minutes
private const val DETAIL_LINES = 3
private const val TAIL_CHARS = 2_000

internal class PortholeGatewayHost(
    private val context: Context,
    private val workspace: PortholeWorkspace,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : LocalGatewayHost {
    /** A disabled Porthole cannot run anything, so it counts as missing. */
    override fun isPortholeInstalled(): Boolean =
        try {
            context.packageManager.getApplicationInfo(PORTHOLE_PACKAGE, 0).enabled
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }

    override suspend fun requestAccess(): LocalHostResult =
        withContext(ioDispatcher) {
            val access = workspace.request()
            val approval = access?.approval
            when {
                access?.granted == true -> LocalHostResult.Done
                approval != null -> LocalHostResult.NeedsUser(approval)
                else -> LocalHostResult.Failed(LocalHostFailure.UNAVAILABLE)
            }
        }

    override suspend fun isGatewayKept(): Boolean? =
        withContext(ioDispatcher) {
            // A Porthole that is gone or disabled keeps nothing, so only one that is there leaves doubt.
            workspace.status()?.keepRunning?.isNotEmpty() ?: false.takeUnless { isPortholeInstalled() }
        }

    override suspend fun installGateway(onPart: (GatewayInstallPart) -> Unit): LocalHostResult =
        withContext(ioDispatcher) {
            val start = workspace.run(arrayOf("sh", "-c", INSTALL_GATEWAY_SCRIPT))
            val command = start?.command ?: return@withContext start.refusal()
            withTimeoutOrNull(INSTALL_TIMEOUT) { awaitExit(command, onPart) } ?: run {
                workspace.stop(command)
                LocalHostResult.Failed(LocalHostFailure.COMMAND_FAILED)
            }
        }

    override suspend fun startGateway(adminToken: String): LocalHostResult =
        withContext(ioDispatcher) {
            stopKeptCommands()
            // The old gateway still holds both ports until its process is gone.
            withTimeoutOrNull(STOP_TIMEOUT) {
                while (workspace
                        .status()
                        ?.live
                        .orEmpty()
                        .isNotEmpty()
                ) {
                    delay(POLL_INTERVAL)
                }
            } ?: return@withContext LocalHostResult.Failed(LocalHostFailure.BUSY)
            val start =
                workspace.run(
                    argv = arrayOf("ferngeist-gateway", "daemon", "run"),
                    env =
                        arrayOf(
                            "FERNGEIST_GATEWAY_LISTEN_ADDR=127.0.0.1:$LOCAL_GATEWAY_PORT",
                            "FERNGEIST_GATEWAY_ADMIN_ADDR=127.0.0.1:$LOCAL_GATEWAY_ADMIN_PORT",
                            "FERNGEIST_GATEWAY_ENABLE_LAN=0",
                            "FERNGEIST_GATEWAY_TAILSCALE_MODE=off",
                            "FERNGEIST_GATEWAY_LOG_DIR=/var/log/ferngeist-gateway",
                            "FERNGEIST_GATEWAY_ADMIN_TOKEN=$adminToken",
                        ),
                    keepRunning = true,
                )
            if (start?.command != null) LocalHostResult.Done else start.refusal()
        }

    override suspend fun stopGateway(): Boolean =
        withContext(ioDispatcher) {
            stopKeptCommands()
            workspace.status()?.keepRunning?.isEmpty() ?: !isPortholeInstalled()
        }

    /** Every kept command in this workspace is a gateway this app started. */
    private fun stopKeptCommands() {
        workspace
            .status()
            ?.keepRunning
            .orEmpty()
            .forEach(workspace::stop)
    }

    private suspend fun awaitExit(
        command: String,
        onPart: (GatewayInstallPart) -> Unit,
    ): LocalHostResult {
        var offset = 0L
        var tail = ""
        while (true) {
            val output = workspace.read(command, offset)
            if (output == null || output.reason != null) return LocalHostResult.Failed(failureFor(output?.reason))
            offset = output.nextOffset
            // A read can end inside a marker, so look at it joined to what came before.
            val seen = tail + output.bytes.decodeToString()
            installPartIn(seen)?.let(onPart)
            tail = seen.takeLast(TAIL_CHARS)
            when {
                output.state == STATE_RUNNING -> if (output.bytes.isEmpty()) delay(POLL_INTERVAL)

                output.state == STATE_EXITED && output.exitCode == 0 -> return LocalHostResult.Done

                // The last chunk and the final state can arrive together, with more output behind them.
                output.bytes.isEmpty() -> return commandFailed(tail)
            }
        }
    }

    private fun commandFailed(tail: String) =
        LocalHostResult.Failed(
            reason = LocalHostFailure.COMMAND_FAILED,
            detail =
                tail
                    .lines()
                    .filter { it.isNotBlank() && !isInstallPartMarker(it) }
                    .takeLast(DETAIL_LINES)
                    .joinToString("\n")
                    .ifEmpty { null },
        )
}

private fun PortholeWorkspace.Start?.refusal(): LocalHostResult {
    val activation = this?.activation
    return if (activation != null) {
        LocalHostResult.NeedsUser(activation)
    } else {
        LocalHostResult.Failed(failureFor(this?.reason))
    }
}

private fun failureFor(reason: String?): LocalHostFailure =
    when (reason) {
        null -> LocalHostFailure.UNAVAILABLE
        REASON_NOT_GRANTED -> LocalHostFailure.ACCESS_LOST
        REASON_BUSY -> LocalHostFailure.BUSY
        else -> LocalHostFailure.COMMAND_FAILED
    }
