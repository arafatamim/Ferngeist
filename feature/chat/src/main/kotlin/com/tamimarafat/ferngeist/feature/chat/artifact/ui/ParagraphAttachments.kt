package com.tamimarafat.ferngeist.feature.chat.artifact.ui

import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.adamglin.compose.markdown.core.model.InlineNode
import com.tamimarafat.ferngeist.core.model.ChatResourceLink
import com.tamimarafat.ferngeist.core.model.artifact.ChatArtifactStat
import com.tamimarafat.ferngeist.feature.chat.artifact.reference.ArtifactPresentation
import com.tamimarafat.ferngeist.feature.chat.artifact.reference.hostHasFile
import com.tamimarafat.ferngeist.feature.chat.artifact.reference.label
import com.tamimarafat.ferngeist.feature.chat.artifact.reference.paragraphArtifacts
import com.tamimarafat.ferngeist.feature.chat.artifact.reference.presentation
import com.tamimarafat.ferngeist.feature.chat.artifact.reference.showsPreview
import com.tamimarafat.ferngeist.feature.chat.ui.LocalWorkspaceFiles
import com.tamimarafat.ferngeist.feature.chat.ui.LocalWorkspaceRoot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** One card: the host [path], its [label], and the size an agent reported until the host's stat answers. */
private data class CardSpec(
    val path: String,
    val label: String,
    val reportedSize: Long? = null,
)

/**
 * The files [inlines] reference, as cards below their paragraph once it has [ended], so a
 * half-written path never gets a card; nothing where the chat has no [ArtifactAccess].
 */
@Composable
internal fun ParagraphAttachments(
    inlines: List<InlineNode>,
    ended: Boolean,
    artifactHost: ArtifactAccess?,
) {
    val host = artifactHost ?: return
    val cards = rememberParagraphCards(inlines)
    val shown = ended && cards.isNotEmpty()
    // Cards already there when the paragraph composes (history, scrolling back) never animate.
    val startsShown = remember { shown }
    // Not composed until shown: the column's spacing would otherwise open a gap early.
    if (shown) CardRow(cards, host, animate = !startsShown)
}

/**
 * The host paths a message links explicitly have their own cards; paragraph mentions keep theirs.
 * Without an artifact host the links still show as inert chips rather than disappearing.
 * [animate] fades each card in as it arrives.
 */
@Composable
internal fun ResourceLinkCards(
    links: List<ChatResourceLink>,
    animate: Boolean,
    artifactHost: ArtifactAccess?,
) {
    if (artifactHost == null) {
        // No host to read the file from: the link still shows, as the single-link renderer does.
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            links.forEach { link ->
                AssistChip(
                    enabled = false,
                    onClick = {},
                    label = { Text(link.name.ifBlank { link.path }) },
                )
            }
        }
        return
    }
    val cards = remember(links) { links.map { CardSpec(it.path, it.name, it.size) } }
    CardRow(cards, artifactHost, animate)
}

/**
 * The CARD files [inlines] reference. References are owned by their paragraph.
 * Workspace paths stay relative to the cwd; explicit resource links name absolute host paths.
 */
@Composable
private fun rememberParagraphCards(inlines: List<InlineNode>): List<CardSpec> {
    val cwd = LocalWorkspaceRoot.current
    val workspace = LocalWorkspaceFiles.current
    val turn = LocalTurnPaths.current
    return remember(inlines, cwd, workspace, turn) {
        paragraphArtifacts(inlines, cwd, turn, workspace)
            .filter { it.presentation == ArtifactPresentation.CARD }
            .map { CardSpec(it.path, it.label) }
    }
}

/** [cards] as a wrapping row in order, described by one host stat call. */
@Composable
private fun CardRow(
    cards: List<CardSpec>,
    host: ArtifactAccess,
    animate: Boolean,
) {
    val unique = remember(cards) { cards.distinctBy { it.path } }
    val paths = remember(unique) { unique.map { it.path } }
    val cached = remember(paths, host) { paths.mapNotNull { path -> host.knownStats[path]?.let { path to it } } }
    val stats by produceState(cached.toMap().takeIf { cached.size == paths.size }, paths, host) {
        // Size and early unavailability are hints: a host that cannot answer leaves plain cards.
        value =
            runCatching { paths.zip(host.stat(paths)).toMap() }
                .onSuccess { host.knownStats.putAll(it) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrDefault(emptyMap())
    }
    val visible = unique.filter { hostHasFile(it.path, stats) }
    if (visible.isEmpty()) return
    // Wraps at the width it is given, never claims it: a user bubble stays as narrow as its content.
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        visible.forEach { card ->
            key(card.path) {
                // Fade only: a live bubble's height spring already carries the size change.
                val entrance = remember { MutableTransitionState(!animate).apply { targetState = true } }
                AnimatedVisibility(entrance, enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec())) {
                    Card(card.path, card.label, host, stats?.get(card.path), card.reportedSize)
                }
            }
        }
    }
}

@Composable
private fun Card(
    path: String,
    label: String,
    host: ArtifactAccess,
    stat: ChatArtifactStat?,
    reportedSize: Long?,
) {
    var loading by remember(path) { mutableStateOf(false) }
    var failed by remember(path) { mutableStateOf(false) }
    // A file the host already reports unreadable shows so before a tap; a later successful open clears it.
    SideEffect(stat) { if (stat?.error != null) failed = true }
    val context = LocalContext.current
    // Leaving composition cancels a fetch in flight, and the cache drops its partial bytes.
    val scope = rememberCoroutineScope()
    val previewPx = with(LocalDensity.current) { (attachmentPreviewWidth / MIN_PREVIEW_ASPECT).roundToPx() }
    // A preview that cannot be fetched or decoded leaves the plain card; a tap still opens the file.
    val preview by produceState<ImageBitmap?>(null, path, stat, host) {
        if (showsPreview(path, stat)) {
            value =
                runCatching { host.thumbnail(path, previewPx) }
                    .onFailure { if (it is CancellationException) throw it }
                    .getOrNull()
        }
    }
    AttachmentCard(
        path = path,
        label = label,
        size = (stat?.size ?: reportedSize)?.let { Formatter.formatShortFileSize(context, it) },
        loading = loading,
        failed = failed,
        onOpen = {
            if (!loading) {
                scope.launch {
                    loading = true
                    failed = !succeeds { host.open(path) }
                    loading = false
                }
            }
        },
        onDownload = { host.download(path, label.substringAfterLast('/').substringAfterLast('\\')) },
        modifier = attachmentCardModifier(preview?.let { it.width.toFloat() / it.height }),
        preview = preview,
    )
}
