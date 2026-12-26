package com.tamimarafat.ferngeist.gateway.porthole

import android.app.PendingIntent
import android.content.ContentResolver
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.core.os.BundleCompat
import java.io.FileNotFoundException

internal const val PORTHOLE_PACKAGE = "com.tamimarafat.porthole"
internal const val STATE_RUNNING = "running"
internal const val STATE_EXITED = "exited"
internal const val REASON_NOT_GRANTED = "notGranted"
internal const val REASON_BUSY = "busy"

/** Fixed: this key is how Porthole finds Ferngeist's one workspace again. */
private const val WORKSPACE_KEY = "ferngeist-gateway"
private const val CONTRACT_VERSION = 2
private const val EXTRA_CONTRACT = "contract"
private const val EXTRA_KEY = "key"
private const val EXTRA_NETWORK = "network"
private const val EXTRA_GRANTED = "granted"
private const val EXTRA_KEEP_RUNNING = "keepRunning"
private const val EXTRA_COMMAND = "command"
private const val EXTRA_OFFSET = "offset"
private const val EXTRA_REASON = "reason"
private val workspaceUri: Uri = Uri.parse("content://$PORTHOLE_PACKAGE.discovery/workspace")

/**
 * Porthole workspace contract version 2 for Ferngeist's workspace, as documented in
 * `docs/client-integration.md` of Porthole v0.1.0. Every call blocks. Null means Porthole gave
 * no usable answer, which says nothing about access.
 */
internal class PortholeWorkspace(
    private val resolver: ContentResolver,
) {
    class Access(
        val granted: Boolean,
        val approval: PendingIntent?,
    )

    class Status(
        val granted: Boolean,
        val live: List<String>,
        val keepRunning: List<String>,
    )

    class Start(
        val command: String?,
        val activation: PendingIntent?,
        val reason: String?,
    )

    class Output(
        val state: String?,
        val nextOffset: Long,
        val bytes: ByteArray,
        val exitCode: Int?,
        val reason: String?,
    )

    fun request(): Access? =
        call("requestWorkspace", WORKSPACE_KEY) {
            putString(EXTRA_KEY, WORKSPACE_KEY)
            putBoolean(EXTRA_NETWORK, true)
        }?.let { Access(it.getBoolean(EXTRA_GRANTED), it.pendingIntent("approval")) }

    fun status(): Status? =
        call("workspace", WORKSPACE_KEY) { putString(EXTRA_KEY, WORKSPACE_KEY) }?.let {
            Status(
                granted = it.getBoolean(EXTRA_GRANTED),
                live = it.getStringArray("live").orEmpty().toList(),
                keepRunning = it.getStringArray(EXTRA_KEEP_RUNNING).orEmpty().toList(),
            )
        }

    fun run(
        argv: Array<String>,
        env: Array<String> = emptyArray(),
        keepRunning: Boolean = false,
    ): Start? =
        call("run", WORKSPACE_KEY) {
            putString(EXTRA_KEY, WORKSPACE_KEY)
            putStringArray("argv", argv)
            putBoolean(EXTRA_KEEP_RUNNING, keepRunning)
            putString("cwd", "")
            putStringArray("env", env)
        }?.let { Start(it.getString(EXTRA_COMMAND), it.pendingIntent("activation"), it.getString(EXTRA_REASON)) }

    fun read(
        command: String,
        offset: Long,
    ): Output? =
        call("read", command) {
            putString(EXTRA_COMMAND, command)
            putLong(EXTRA_OFFSET, offset)
        }?.let {
            val bytes = it.getByteArray("output") ?: ByteArray(0)
            Output(
                state = it.getString("state"),
                nextOffset = it.getLong(EXTRA_OFFSET, offset) + bytes.size,
                bytes = bytes,
                exitCode = if (it.containsKey("exitCode")) it.getInt("exitCode") else null,
                reason = it.getString(EXTRA_REASON),
            )
        }

    fun stop(command: String) {
        call("stop", command) { putString(EXTRA_COMMAND, command) }
    }

    /** A two-way stream to [port] on the workspace's loopback. */
    fun openStream(port: Int): ParcelFileDescriptor {
        val uri =
            workspaceUri
                .buildUpon()
                .appendPath(WORKSPACE_KEY)
                .appendPath("port")
                .appendPath(port.toString())
                .build()
        return resolver.openFileDescriptor(uri, "rw") ?: throw FileNotFoundException("No workspace stream")
    }

    private fun call(
        method: String,
        arg: String,
        fill: Bundle.() -> Unit,
    ): Bundle? {
        val extras = Bundle().apply(fill).apply { putInt(EXTRA_CONTRACT, CONTRACT_VERSION) }
        val reply =
            try {
                resolver.call(workspaceUri, method, arg, extras)
            } catch (_: IllegalArgumentException) {
                // No such provider: Porthole is missing or disabled.
                null
            } catch (_: SecurityException) {
                null
            }
        return reply?.takeIf { it.getInt(EXTRA_CONTRACT) == CONTRACT_VERSION }
    }

    private fun Bundle.pendingIntent(name: String): PendingIntent? =
        BundleCompat.getParcelable(this, name, PendingIntent::class.java)
}
