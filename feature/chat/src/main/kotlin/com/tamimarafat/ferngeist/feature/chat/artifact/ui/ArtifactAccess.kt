package com.tamimarafat.ferngeist.feature.chat.artifact.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import com.tamimarafat.ferngeist.core.model.artifact.ChatArtifactReader
import com.tamimarafat.ferngeist.core.model.artifact.ChatArtifactStat
import com.tamimarafat.ferngeist.feature.chat.R
import com.tamimarafat.ferngeist.feature.chat.artifact.storage.ArtifactCache
import com.tamimarafat.ferngeist.feature.chat.artifact.storage.CachedArtifact
import com.tamimarafat.ferngeist.feature.chat.artifact.storage.decodeThumbnail
import com.tamimarafat.ferngeist.feature.chat.artifact.storage.exportArtifact
import com.tamimarafat.ferngeist.feature.chat.artifact.storage.shareArtifact
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * What the chat does with a file it references, bound to the chat that referenced it: an attachment
 * card opens, saves and previews it; a file chip or tool call opens it in the file sheet.
 */
@Stable
internal class ArtifactAccess(
    /** Fetches [path] and opens it; throws when it cannot be read. */
    val open: suspend (path: String) -> Unit,
    /** Asks where to save [path] as [name], then saves it. */
    val download: (path: String, name: String) -> Unit,
    /** Describes [paths] without reading them, one entry per path in order; throws when the host cannot be asked. */
    val stat: suspend (paths: List<String>) -> List<ChatArtifactStat>,
    /** Fetches [path] into the cache a later open reuses, decoded within [maxPx]; throws when it cannot be read or decoded. */
    val thumbnail: suspend (path: String, maxPx: Int) -> ImageBitmap,
    /** Opens one of [candidates] at an optional line in the file sheet, asking which when a name is shared. */
    val openFile: (candidates: List<String>, line: Int?) -> Unit,
) {
    /** The host's last answers, so what is scrolled back into view is placed without waiting for them again. */
    val knownStats = mutableStateMapOf<String, ChatArtifactStat>()

    /** Paths file chips ask about, answered in batches by [answerWanted]. */
    val wanted = Channel<String>(Channel.UNLIMITED)

    /** Asks the host about [wanted] paths until cancelled; a host that cannot be asked leaves them present. */
    suspend fun answerWanted() {
        for (first in wanted) {
            val queued = sequenceOf(first) + generateSequence { wanted.tryReceive().getOrNull() }
            queued.distinct().chunked(MAX_STAT_PATHS).toList().forEach { paths ->
                runCatching { knownStats.putAll(paths.zip(stat(paths))) }
                    .onFailure { failure ->
                        if (failure is CancellationException) throw failure
                        val unanswered = paths.filterNot { it in knownStats }
                        knownStats.putAll(unanswered.associateWith { ChatArtifactStat(size = null, error = null) })
                    }
            }
        }
    }
}

// The gateway rejects a longer stat request.
private const val MAX_STAT_PATHS = 64

/** The files the turn's tool calls name, so a bare name in prose resolves to the file the turn touched. */
internal val LocalTurnPaths = compositionLocalOf<Set<String>> { emptySet() }

/** Runs [block], false when it failed; cancellation still propagates. */
internal suspend fun succeeds(block: suspend () -> Unit): Boolean =
    runCatching { block() }.onFailure { if (it is CancellationException) throw it }.isSuccess

private data class PendingArtifactDownload(
    val path: String,
    val identity: String,
)

private val pendingDownloadSaver =
    listSaver<PendingArtifactDownload?, String>(
        save = { pending -> pending?.let { listOf(it.path, it.identity) }.orEmpty() },
        restore = { saved -> saved.takeIf { it.isNotEmpty() }?.let { PendingArtifactDownload(it[0], it[1]) } },
    )

/**
 * The chat's [ArtifactAccess]: files open in another app through a read-only content URI, save
 * through the system picker, and open in the file sheet through [openFile]. Null when [enabled] is false.
 */
@Composable
internal fun rememberArtifactAccess(
    reader: () -> ChatArtifactReader?,
    cache: ArtifactCache,
    io: CoroutineDispatcher,
    snackbar: SnackbarHostState,
    enabled: Boolean,
    openFile: (List<String>, Int?) -> Unit,
): ArtifactAccess? {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentReader by rememberUpdatedState(reader)
    // The reader and path a Download chose, kept while the picker is open so the save reads
    // from the chat the card belongs to even if it reconnects meanwhile.
    var pending by rememberSaveable(stateSaver = pendingDownloadSaver) {
        mutableStateOf<PendingArtifactDownload?>(null)
    }
    var pendingReader by remember { mutableStateOf<ChatArtifactReader?>(null) }
    val noViewer = stringResource(R.string.artifact_no_viewer)
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
            val request = pending ?: return@rememberLauncherForActivityResult
            val bound = pendingReader ?: currentReader()?.takeIf { it.identity == request.identity }
            pending = null
            pendingReader = null
            // No destination means the reader cancelled: nothing is saved and nothing is reported.
            if (uri != null) scope.launch { snackbar.showSnackbar(context.save(cache, io, bound, request.path, uri)) }
        }
    if (!enabled) return null
    val access =
        remember(context, cache, picker, snackbar, noViewer, openFile) {
            ArtifactAccess(
                open = { path ->
                    val bound = requireWorkspace(currentReader(), "read $path from")
                    cache.use(bound, path) { artifact ->
                        val shared =
                            withContext(io) { shareArtifact(artifact, File(context.cacheDir, "artifact-shares")) }
                        if (!context.view(artifact.copy(file = shared))) snackbar.showSnackbar(noViewer)
                    }
                },
                download = { path, name ->
                    currentReader()?.let {
                        pending = PendingArtifactDownload(path, it.identity)
                        pendingReader = it
                        picker.launch(name)
                    }
                },
                stat = { paths ->
                    requireWorkspace(currentReader(), "describe files from").stat(paths)
                },
                thumbnail = { path, maxPx ->
                    val bound = requireWorkspace(currentReader(), "read $path from")
                    cache.use(bound, path) { artifact -> withContext(io) { decodeThumbnail(artifact, maxPx) } }
                },
                openFile = openFile,
            )
        }
    LaunchedEffect(access) { access.answerWanted() }
    return access
}

/** [reader], or a failure saying the chat has no gateway workspace to [purpose]. */
private fun requireWorkspace(
    reader: ChatArtifactReader?,
    purpose: String,
): ChatArtifactReader = reader ?: throw IOException("No gateway workspace to $purpose")

/** The snackbar message for saving [path] to [destination]; a failed save removes the partial document. */
private suspend fun Context.save(
    cache: ArtifactCache,
    io: CoroutineDispatcher,
    reader: ChatArtifactReader?,
    path: String,
    destination: Uri,
): String {
    val name = path.substringAfterLast('/').substringAfterLast('\\')
    var saved = false
    try {
        saved =
            succeeds {
                cache.use(checkNotNull(reader) { "The original gateway is unavailable" }, path) { artifact ->
                    val open = { contentResolver.openOutputStream(destination, "wt") }
                    withContext(io) { exportArtifact(artifact, open) }
                }
            }
        return getString(if (saved) R.string.artifact_saved else R.string.artifact_save_failed, name)
    } finally {
        if (!saved) {
            withContext(NonCancellable + io) {
                runCatching { DocumentsContract.deleteDocument(contentResolver, destination) }
            }
        }
    }
}

/** Opens [artifact] in another app under a temporary read grant; false when no app can show it. */
internal fun Context.view(artifact: CachedArtifact): Boolean {
    val uri = FileProvider.getUriForFile(this, "$packageName.artifacts", artifact.file)
    val view =
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, artifact.mimeType)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return runCatching { startActivity(view) }.onFailure { if (it !is ActivityNotFoundException) throw it }.isSuccess
}
