package com.tamimarafat.ferngeist.acp.bridge.session.persist

import com.tamimarafat.ferngeist.acp.bridge.session.SessionLoadState
import com.tamimarafat.ferngeist.acp.bridge.session.SessionSnapshot
import com.tamimarafat.ferngeist.core.model.chatIdFor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * One file per chat holding its runtime's saved state, so a chat draws at once after process
 * death. Files, not Room: a long chat's state outgrows what a cursor window reads back.
 *
 * The format version is part of the file name, so a state saved by an older layout is never
 * read: it only costs that chat a full load, and pruning deletes it. Only the [maxChats] most
 * recently saved chats are kept, none unsaved for [STALE_STATE_MS], and only states within
 * [maxBytes]: past it, a chat's file costs more flash and memory than the full load it saves.
 */
class SessionStateStore(
    private val dir: File,
    private val maxChats: Int = 32,
    private val maxBytes: Long = MAX_STATE_BYTES,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun read(chatId: String): String? =
        withContext(ioDispatcher) {
            try {
                file(chatId).takeIf { it.exists() && it.length() <= maxBytes }?.readText()
            } catch (_: IOException) {
                null
            }
        }

    suspend fun delete(chatId: String) {
        withContext(ioDispatcher) { file(chatId).delete() }
    }

    /** Deletes the saved states of chats on servers not in [serverIds], older format versions included. */
    suspend fun retainServers(serverIds: Set<String>) {
        withContext(ioDispatcher) {
            dir
                .listFiles { file -> file.name.endsWith(SUFFIX) }
                ?.filterNot { isChatOf(it.chatId(), serverIds) }
                ?.forEach { it.delete() }
        }
    }

    /** The chat id a state file is named after, past its `v<version>-` prefix. */
    private fun File.chatId() = URLDecoder.decode(name.substringAfter('-').removeSuffix(SUFFIX), "UTF-8")

    /** Prunes now; saves prune too, but stale states must also go when nothing saves. */
    suspend fun prune() {
        withContext(ioDispatcher) { pruneFiles() }
    }

    /**
     * Saves [chatId]'s state when its ready snapshot settles (a load or turn ends, or the user
     * stops it) and when the app leaves the foreground, where Android may kill it. Not per update:
     * each save rewrites the whole state, so a process death mid-turn loses that turn's tail,
     * which a reattach refills.
     */
    suspend fun keepSaved(
        chatId: String,
        snapshot: StateFlow<SessionSnapshot>,
        appInForeground: StateFlow<Boolean>,
        save: suspend () -> ((OutputStream) -> Unit)?,
    ) {
        val settled =
            snapshot
                .filter { it.loadState == SessionLoadState.READY }
                .map { it.isStreaming }
                .distinctUntilChanged()
                .filter { streaming -> !streaming }
        val backgrounded =
            appInForeground.drop(1).filter { foreground ->
                !foreground && snapshot.value.loadState == SessionLoadState.READY
            }
        merge(settled, backgrounded).collect {
            withContext(ioDispatcher) { ignoringIoFailure { save()?.let { state -> write(chatId, state) } } }
        }
    }

    /**
     * Replaces [chatId]'s state atomically: a reader sees the old file or the new one, never half.
     * A state past [maxBytes] removes the old file instead, so the chat does a full load.
     */
    private fun write(
        chatId: String,
        state: (OutputStream) -> Unit,
    ) {
        val file = file(chatId)
        try {
            file.replaceAtomically { out -> state(BoundedOutputStream(out, maxBytes)) }
        } catch (_: StateTooLarge) {
            file.delete()
        }
        pruneFiles()
    }

    // Only state and temp files: the hub's open-chat list shares this directory and must never be pruned.
    private fun pruneFiles() {
        val now = System.currentTimeMillis()
        val files = dir.listFiles().orEmpty()
        // A live write takes seconds; a temp file this old lost its process mid-write.
        files
            .filter { it.name.endsWith(TEMP_SUFFIX) && now - it.lastModified() > ORPHAN_TEMP_MS }
            .forEach { it.delete() }
        files
            .filter { it.name.endsWith(SUFFIX) }
            .sortedByDescending { it.lastModified() }
            .filterIndexed { rank, state -> rank >= maxChats || now - state.lastModified() > STALE_STATE_MS }
            .forEach { it.delete() }
    }

    private fun file(chatId: String) =
        File(dir, "v$SAVED_STATE_FORMAT_VERSION-${URLEncoder.encode(chatId, "UTF-8")}$SUFFIX")

    // These writes run in the hub's own coroutines, where a throw would end the chat's
    // observer; a lost save only costs a reattach refill.
    private inline fun ignoringIoFailure(block: () -> Unit) {
        try {
            block()
        } catch (_: IOException) {
            // Retried by the next save.
        }
    }

    private companion object {
        const val SUFFIX = ".json"
    }
}

private const val MAX_STATE_BYTES = 8L * 1024 * 1024
private const val STALE_STATE_MS = 7L * 24 * 60 * 60 * 1000
private const val ORPHAN_TEMP_MS = 60L * 60 * 1000
private const val TEMP_SUFFIX = ".tmp"

/** Whether [chatId] names a chat on one of [serverIds]; prefix-matched, so a session id may hold `/`. */
internal fun isChatOf(
    chatId: String,
    serverIds: Set<String>,
) = serverIds.any { chatId.startsWith(chatIdFor(it, "")) }

/** Fails the write that takes it past [maxBytes], so an oversized state stops encoding there. */
private class BoundedOutputStream(
    out: OutputStream,
    private val maxBytes: Long,
) : FilterOutputStream(out) {
    private var written = 0L

    override fun write(b: Int) {
        count(1)
        out.write(b)
    }

    override fun write(
        b: ByteArray,
        off: Int,
        len: Int,
    ) {
        count(len)
        out.write(b, off, len)
    }

    private fun count(bytes: Int) {
        written += bytes
        if (written > maxBytes) throw StateTooLarge()
    }
}

private class StateTooLarge : IOException("saved state exceeds its byte budget")

/**
 * Replaces this file with what [write] writes, atomically: a reader sees the old file or the new
 * one, never half. A failed [write] leaves the old file and no temp file behind.
 */
internal fun File.replaceAtomically(write: (OutputStream) -> Unit) {
    // The temp file sits beside the target, so the rename stays on one filesystem.
    val dir = checkNotNull(absoluteFile.parentFile).apply { mkdirs() }
    val temp = File.createTempFile("state", TEMP_SUFFIX, dir)
    var replaced = false
    try {
        temp.outputStream().use(write)
        replaced = temp.renameTo(this)
    } finally {
        if (!replaced) temp.delete()
    }
}
