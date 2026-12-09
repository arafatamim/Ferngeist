package com.tamimarafat.ferngeist.feature.chat.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import com.agentclientprotocol.model.ToolCallStatus
import com.tamimarafat.ferngeist.core.common.blob.BlobCache
import com.tamimarafat.ferngeist.core.common.ui.handCursor
import com.tamimarafat.ferngeist.core.common.ui.motion.rememberReduceMotion
import com.tamimarafat.ferngeist.core.model.AssistantSegment
import com.tamimarafat.ferngeist.core.model.ChatImageData
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.MessageDeliveryStatus
import com.tamimarafat.ferngeist.feature.chat.MarkdownRenderedDocument
import com.tamimarafat.ferngeist.feature.chat.R
import com.tamimarafat.ferngeist.feature.chat.SegmentBlock
import com.tamimarafat.ferngeist.feature.chat.artifact.ui.ArtifactHost
import com.tamimarafat.ferngeist.feature.chat.artifact.ui.LocalAttachmentSurface
import com.tamimarafat.ferngeist.feature.chat.artifact.ui.LocalTurnPaths
import com.tamimarafat.ferngeist.feature.chat.artifact.ui.ResourceLinkCards
import com.tamimarafat.ferngeist.feature.chat.displayBlocks
import com.tamimarafat.ferngeist.feature.chat.markdown.InlineChips
import com.tamimarafat.ferngeist.feature.chat.markdown.MarkdownBlocks
import com.tamimarafat.ferngeist.feature.chat.markdown.RunReveal
import com.tamimarafat.ferngeist.feature.chat.markdown.documentMarkdownTypography
import com.tamimarafat.ferngeist.feature.chat.markdown.image.TranscriptImageLoader
import com.tamimarafat.ferngeist.feature.chat.markdown.markdownReadingWidth
import com.tamimarafat.ferngeist.feature.chat.markdown.rememberReducedMotion
import com.tamimarafat.ferngeist.feature.chat.markdown.revealLength
import com.tamimarafat.ferngeist.feature.chat.selection.QuoteSelectionContainer
import com.tamimarafat.ferngeist.feature.chat.ui.audio.AudioPlaybackController
import com.tamimarafat.ferngeist.feature.chat.ui.content.AssistantContent
import com.tamimarafat.ferngeist.feature.chat.ui.message.PlanBubble
import com.tamimarafat.ferngeist.feature.chat.ui.message.StreamingIndicator
import com.tamimarafat.ferngeist.feature.chat.ui.message.UserContentBlocks
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.coroutines.delay

@Composable
internal fun MessageBubble(
    message: ChatMessage,
    markdownDocuments: ImmutableMap<String, MarkdownRenderedDocument>,
    showStreamingIndicator: Boolean,
    turnSegments: List<AssistantSegment>?,
    onThoughtClick: (String) -> Unit,
    onToolCallClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    onRetryMessage: ((String) -> Unit)? = null,
    artifactHost: ArtifactHost?,
    audioPlaybackController: AudioPlaybackController?,
    blobCache: BlobCache?,
    transcriptImages: TranscriptImageLoader?,
    quoteSelection: ((String) -> Unit)?,
    fileOpener: ((List<String>, Int?) -> Unit)?,
    activeRails: MutableIntState?,
) {
    val isUser = message.role == ChatMessage.Role.USER
    val reveals =
        remember(message.id) {
            BubbleReveals(markdownDocuments.mapValues { (_, document) -> document.blocks.sumOf { it.revealLength() } })
        }
    // Re-derived per message change so runs added by the latest chunk are tracked. Text can still
    // be revealing after the stream ends, and the bubble keeps growing until it settles.
    val revealing by remember(message) { derivedStateOf { reveals.isRevealing } }
    val growing = message.isStreaming || revealing
    // Appended while this screen watched (a reply streaming in, a message just sent), as opposed
    // to history. Such a bubble expands in, and keeps animating its height and following the
    // bottom for as long as it stays composed: dropping both the moment the stream and reveal
    // ended cut the last line's height spring short, and the bubble popped to full height
    // unfollowed. History never moves on its own, so a restored scroll position is never pulled.
    val bornLive = remember { message.isStreaming || message.status != MessageDeliveryStatus.SENT }
    val live = bornLive || growing
    val entrance = remember { MutableTransitionState(!bornLive).apply { targetState = true } }
    var fullscreenImage by remember { mutableStateOf<ChatImageData?>(null) }

    AnimatedVisibility(
        visibleState = entrance,
        modifier =
            modifier.fillMaxWidth(),
        enter =
            fadeIn(tween(ENTRANCE_FADE_MS)) +
                expandVertically(spring(stiffness = Spring.StiffnessMediumLow), expandFrom = Alignment.Top),
    ) {
        BubbleContent(
            message = message,
            isUser = isUser,
            markdownDocuments = markdownDocuments,
            reveals = reveals,
            live = live,
            showStreamingIndicator = showStreamingIndicator,
            turnSegments = turnSegments,
            onThoughtClick = onThoughtClick,
            onToolCallClick = onToolCallClick,
            onRetryMessage = onRetryMessage,
            onImageClick = { fullscreenImage = it },
            artifactHost = artifactHost,
            audioPlaybackController = audioPlaybackController,
            blobCache = blobCache,
            transcriptImages = transcriptImages,
            quoteSelection = quoteSelection,
            fileOpener = fileOpener,
            activeRails = activeRails,
        )
    }

    fullscreenImage?.let { image ->
        ImageFullscreenViewer(image = image, onDismiss = { fullscreenImage = null })
    }
}

/** The bubble's row: a user prompt at the end, or the assistant's content at the start. */
@Composable
private fun BubbleContent(
    message: ChatMessage,
    isUser: Boolean,
    markdownDocuments: ImmutableMap<String, MarkdownRenderedDocument>,
    reveals: BubbleReveals,
    live: Boolean,
    showStreamingIndicator: Boolean,
    turnSegments: List<AssistantSegment>?,
    onThoughtClick: (String) -> Unit,
    onToolCallClick: (String) -> Unit,
    onRetryMessage: ((String) -> Unit)?,
    onImageClick: (ChatImageData) -> Unit,
    artifactHost: ArtifactHost?,
    audioPlaybackController: AudioPlaybackController?,
    blobCache: BlobCache?,
    transcriptImages: TranscriptImageLoader?,
    quoteSelection: ((String) -> Unit)?,
    fileOpener: ((List<String>, Int?) -> Unit)?,
    activeRails: MutableIntState?,
) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = if (isUser) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        if (isUser) {
            UserMessageBubble(
                message = message,
                onRetryMessage = onRetryMessage,
                onImageClick = onImageClick,
                artifactHost = artifactHost,
                audioPlaybackController = audioPlaybackController,
                quoteSelection = quoteSelection,
            )
        } else {
            AssistantMessageContent(
                message = message,
                markdownDocuments = markdownDocuments,
                reveals = reveals,
                showStreamingIndicator = showStreamingIndicator,
                turnSegments = turnSegments,
                onThoughtClick = onThoughtClick,
                onToolCallClick = onToolCallClick,
                onImageClick = onImageClick,
                // Height springs to each new line instead of jumping by a line at a time. Only on a
                // live bubble: on history it would animate unrelated size changes (rotation).
                artifactHost = artifactHost,
                audioPlaybackController = audioPlaybackController,
                blobCache = blobCache,
                transcriptImages = transcriptImages,
                quoteSelection = quoteSelection,
                fileOpener = fileOpener,
                activeRails = activeRails,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .then(
                            // Paused while a tool group folds: chasing the fold's expressive spring
                            // with this softer one made live folds feel unlike history's.
                            if (live && reveals.foldsInFlight.intValue == 0) {
                                Modifier.animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
                            } else {
                                Modifier
                            },
                        ),
            )
        }
    }
}

private const val ENTRANCE_FADE_MS = 220

/** Shared with [PinnedPrompt], whose chip must read as the same bubble. */
internal val userBubbleShape =
    RoundedCornerShape(
        topStart = 20.dp,
        topEnd = 20.dp,
        bottomStart = 20.dp,
        bottomEnd = 8.dp,
    )

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun UserMessageBubble(
    message: ChatMessage,
    onRetryMessage: ((String) -> Unit)?,
    onImageClick: (ChatImageData) -> Unit,
    artifactHost: ArtifactHost?,
    audioPlaybackController: AudioPlaybackController?,
    quoteSelection: ((String) -> Unit)?,
    maxLines: Int = Int.MAX_VALUE,
) {
    // A prompt that never went out is not a prompt: the bubble wears the error container until it
    // is retried, so the strip reads the failure before it reads a word.
    val failed = message.status == MessageDeliveryStatus.FAILED
    val containerColor =
        if (failed) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer
    val contentColor =
        if (failed) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
    val onRetry =
        if (onRetryMessage != null && message.status == MessageDeliveryStatus.FAILED) {
            { onRetryMessage(message.clientId ?: message.id) }
        } else {
            null
        }
    // The card *is* the in-flight state: it breathes, with no glyph next to the prompt. Easing
    // reverses at each end so the breath has no seam. With motion off the bubble holds still and
    // the footer says "Sending" instead, or an unsent prompt would look exactly like a delivered one.
    val reduceMotion = rememberReduceMotion()
    val sendingPulse =
        if (message.status == MessageDeliveryStatus.SENDING && !reduceMotion) {
            val alpha by
                rememberInfiniteTransition(label = "sendingPulse").animateFloat(
                    initialValue = 1f,
                    targetValue = SENDING_PULSE_MIN_ALPHA,
                    animationSpec =
                        infiniteRepeatable(
                            animation = tween(SENDING_PULSE_HALF_PERIOD_MILLIS, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse,
                        ),
                    label = "sendingAlpha",
                )
            alpha
        } else {
            1f
        }
    // Flat: the bubble rests in the list. Only the pinned copy floats over content and casts a shadow.
    Card(
        colors =
            CardDefaults.cardColors(
                containerColor = containerColor,
                contentColor = contentColor,
            ),
        shape = userBubbleShape,
        modifier =
            Modifier
                .widthIn(max = 420.dp)
                .alpha(sendingPulse),
    ) {
        // The bubble's attachments sit on paper, not on a sibling of the bubble's own tone: a tinted
        // card melts into the container, and a raised neutral one is nearly the same colour.
        val paper = MaterialTheme.colorScheme.surface
        CompositionLocalProvider(LocalAttachmentSurface provides paper) {
            UserMessageContent(
                message = message,
                textColor = contentColor,
                onRetry = onRetry,
                onImageClick = { onImageClick(it) },
                maxLines = maxLines,
                reduceMotion = reduceMotion,
                artifactHost = artifactHost,
                audioPlaybackController = audioPlaybackController,
                quoteSelection = quoteSelection,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
    }
}

/** Deep enough to read as a pulse at a glance, shallow enough to keep the prompt legible. */
private const val SENDING_PULSE_MIN_ALPHA = 0.55f

/** One breath every 1.6s: slow enough to stay calm in a strip of held prompts. */
private const val SENDING_PULSE_HALF_PERIOD_MILLIS = 800

/**
 * Prompts the agent has not taken yet, pinned above the composer in send order. Each leaves
 * when its echo lands in the transcript. Swiping one sideways drops it; swiping one up
 * force-sends it. Neither works mid-send.
 */
@Composable
internal fun PendingPromptQueue(
    messages: List<ChatMessage>,
    onRetryMessage: (String) -> Unit,
    onForceSendMessage: (String) -> Unit,
    onRemoveMessage: (String) -> Unit,
    onRestingHeight: (Int) -> Unit,
    audioPlaybackController: AudioPlaybackController?,
    quoteSelection: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .widthIn(max = 720.dp)
                .fillMaxWidth()
                .animateContentSize()
                .heightIn(max = pendingQueueMaxHeight)
                // Inside the size animation: it becomes list padding, and a per-frame height
                // recomposed the chat screen and moved the runway glide's target on every send.
                .onSizeChanged { onRestingHeight(it.height) }
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.End,
    ) {
        messages.forEach { message ->
            key(message.clientId ?: message.id) {
                SwipeToDismissBox(
                    state = rememberSwipeToDismissBoxState(),
                    backgroundContent = {},
                    modifier = Modifier.padding(bottom = 8.dp),
                    gesturesEnabled = message.status != MessageDeliveryStatus.SENDING,
                    onDismiss = { onRemoveMessage(message.clientId ?: message.id) },
                ) {
                    SwipeUpToSend(
                        enabled = message.status == MessageDeliveryStatus.QUEUED,
                        onSend = { onForceSendMessage(message.clientId ?: message.id) },
                    ) {
                        UserMessageBubble(
                            message = message,
                            onRetryMessage = onRetryMessage,
                            onImageClick = {},
                            maxLines = PENDING_PROMPT_MAX_LINES,
                            artifactHost = null,
                            audioPlaybackController = audioPlaybackController,
                            quoteSelection = quoteSelection,
                        )
                    }
                }
            }
        }
    }
}

private val pendingQueueMaxHeight = 200.dp
private const val PENDING_PROMPT_MAX_LINES = 3

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun UserMessageContent(
    message: ChatMessage,
    textColor: Color,
    artifactHost: ArtifactHost?,
    audioPlaybackController: AudioPlaybackController?,
    quoteSelection: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    onImageClick: ((ChatImageData) -> Unit)? = null,
    maxLines: Int = Int.MAX_VALUE,
    reduceMotion: Boolean = false,
) {
    Column(modifier = modifier) {
        UserContentBlocks(
            blocks = message.contentBlocks,
            textColor = textColor,
            maxLines = maxLines,
            onImageClick = onImageClick,
            artifactHost = artifactHost,
            audioPlaybackController = audioPlaybackController,
            quoteSelection = quoteSelection,
        )
        // The state sits under the prompt, not beside its last line: a badge sharing that row
        // aligned to the text baseline (48dp target against a 20dp line) and took width from
        // the first line of the prompt. A pulsing SENDING bubble shows nothing here; a still one
        // (motion off) must say what it is, so its caption is the only thing carrying the state.
        AnimatedVisibility(
            visible =
                message.role == ChatMessage.Role.USER &&
                    message.status != MessageDeliveryStatus.SENT &&
                    (message.status != MessageDeliveryStatus.SENDING || reduceMotion),
            modifier = Modifier.align(Alignment.End),
            enter = fadeIn() + expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()),
            exit = fadeOut() + shrinkVertically(MaterialTheme.motionScheme.fastSpatialSpec()),
        ) {
            DeliveryStatusBadge(
                status = message.status,
                onRetry = onRetry,
                reduceMotion = reduceMotion,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/**
 * Small themed badge indicating the delivery status of a user message.
 *
 * - [MessageDeliveryStatus.QUEUED]: clock/schedule icon followed by the localized "Queued" label,
 *   both in the bubble's content color; quiet on purpose — waiting is the calm state and the
 *   FAILED row is the one that asks for action.
 * - [MessageDeliveryStatus.SENDING]: nothing when the bubble pulses; with system animations off
 *   the bubble cannot pulse, so it carries the localized "Sending" label instead.
 * - [MessageDeliveryStatus.FAILED]: a filled "Retry" pill that triggers [onRetry]; without a handler
 *   it degrades to the plain "Failed to send" caption rather than a dead tap target.
 * - [MessageDeliveryStatus.SENT]: not rendered (the caller skips this composable entirely).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DeliveryStatusBadge(
    status: MessageDeliveryStatus,
    onRetry: (() -> Unit)?,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val springSpec =
        spring<Float>(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium,
        )
    AnimatedContent(
        targetState = status,
        transitionSpec = {
            (
                fadeIn(springSpec) +
                    scaleIn(
                        initialScale = 0.6f,
                        animationSpec = springSpec,
                    )
            ) togetherWith (
                fadeOut(springSpec) +
                    scaleOut(
                        targetScale = 0.6f,
                        animationSpec = springSpec,
                    )
            )
        },
        label = "DeliveryStatusBadge",
        modifier = modifier,
    ) { currentStatus ->
        when (currentStatus) {
            MessageDeliveryStatus.QUEUED -> {
                // Label, not a lone glyph: the grey clock read as decoration and vanished in dark
                // theme. "Queued" also tells a first-time reader the prompt is waiting, not lost.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.chat_status_queued),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            MessageDeliveryStatus.SENDING -> {
                // The bubble pulses; a glyph here would fight it. Still bubbles need the word.
                if (reduceMotion) {
                    Text(
                        text = stringResource(R.string.chat_status_sending),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            MessageDeliveryStatus.FAILED -> {
                FailedStatusContent(onRetry)
            }
            MessageDeliveryStatus.SENT -> { /* never rendered */ }
        }
    }
}

@Composable
private fun FailedStatusContent(onRetry: (() -> Unit)?) {
    if (onRetry == null) {
        // No handler, no promise: say the state without offering a tap that does nothing.
        Text(
            text = stringResource(R.string.chat_status_failed),
            style = MaterialTheme.typography.labelSmall,
        )
        return
    }
    // FAILED is the one pending state that asks for something, so it is the one that spends the
    // accent: a filled retry pill naming the action, on a full-size announced target.
    Surface(
        onClick = onRetry,
        color = MaterialTheme.colorScheme.error,
        contentColor = MaterialTheme.colorScheme.onError,
        shape = CircleShape,
        modifier =
            Modifier
                .minimumInteractiveComponentSize()
                .handCursor(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.chat_status_retry),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun AssistantMessageContent(
    message: ChatMessage,
    markdownDocuments: ImmutableMap<String, MarkdownRenderedDocument>,
    reveals: BubbleReveals,
    showStreamingIndicator: Boolean,
    turnSegments: List<AssistantSegment>?,
    onThoughtClick: (String) -> Unit,
    onToolCallClick: (String) -> Unit,
    onImageClick: (ChatImageData) -> Unit,
    artifactHost: ArtifactHost?,
    audioPlaybackController: AudioPlaybackController?,
    blobCache: BlobCache?,
    transcriptImages: TranscriptImageLoader?,
    quoteSelection: ((String) -> Unit)?,
    fileOpener: ((List<String>, Int?) -> Unit)?,
    activeRails: MutableIntState?,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        // One block per run, walked in segment order so a turn that interleaves reasoning, prose
        // and tool calls still reads the way the agent produced it. Grouping must not reorder:
        // collecting thoughts and prose in separate passes would hoist every reasoning bubble
        // above the prose that preceded it.
        val liveSegmentId =
            message.segments
                .lastOrNull()
                ?.id
                .takeIf { message.isStreaming }
        val blocks = message.segments.displayBlocks()
        val turnPaths = remember(message.segments) { message.segments.fileReferences() }
        val fileChips = rememberFileChips(turnPaths, message.isStreaming, fileOpener)
        CompositionLocalProvider(LocalTurnPaths provides turnPaths) {
            // Blocks after a revealing run wait for it. Reset inside this restart scope:
            // retaining a closed gate across recompositions would remove every block.
            var gateOpen = true
            blocks.forEach { block ->
                if (!gateOpen) return@forEach
                val blockKey = block.key
                key(blockKey) {
                    if (block is SegmentBlock.Run && block.kind == AssistantSegment.Kind.MESSAGE) {
                        AssistantProseBlock(
                            block = block,
                            markdownDocuments = markdownDocuments,
                            isStreaming = message.isStreaming,
                            isTail = block === blocks.last(),
                            reveals = reveals,
                            fileChips = fileChips,
                            artifactHost = artifactHost,
                            transcriptImages = transcriptImages,
                            quoteSelection = quoteSelection,
                        ) { gateOpen = it }
                    } else {
                        AssistantBlock(
                            block = block,
                            isTail = block === blocks.last(),
                            message = message,
                            liveSegmentId = liveSegmentId,
                            reveals = reveals,
                            onToolCallClick = onToolCallClick,
                            onThoughtClick = onThoughtClick,
                            onImageClick = onImageClick,
                            artifactHost = artifactHost,
                            audioPlaybackController = audioPlaybackController,
                            blobCache = blobCache,
                            activeRails = activeRails,
                        )
                    }
                }
            }

            TurnFooter(
                message = message,
                reveals = reveals,
                showStreamingIndicator = showStreamingIndicator,
                turnSegments = turnSegments,
                settled = gateOpen,
                onToolCallClick = onToolCallClick,
            )
        }
    }
}

/** A run of tool calls or reasoning, drawn on the rail, followed by the bubble's usual gap. */
@Composable
private fun AssistantToolGroup(
    items: List<SegmentBlock>,
    isStreaming: Boolean,
    isTail: Boolean,
    liveSegmentId: String?,
    startedAtMs: Long?,
    reveals: BubbleReveals,
    onToolCallClick: (String) -> Unit,
    onThoughtClick: (String) -> Unit,
    activeRails: MutableIntState?,
) {
    ToolCallGroup(
        items = items,
        isStreaming = isStreaming,
        isTail = isTail,
        liveSegmentId = liveSegmentId,
        onToolCallClick = onToolCallClick,
        onThoughtClick = onThoughtClick,
        foldsInFlight = reveals.foldsInFlight,
        startedAtMs = startedAtMs,
        activeRails = activeRails,
    )
    Spacer(modifier = Modifier.height(8.dp))
}

/** One non-prose block of an assistant message. */
@Composable
private fun ColumnScope.AssistantBlock(
    block: SegmentBlock,
    isTail: Boolean,
    message: ChatMessage,
    liveSegmentId: String?,
    reveals: BubbleReveals,
    onToolCallClick: (String) -> Unit,
    onThoughtClick: (String) -> Unit,
    onImageClick: (ChatImageData) -> Unit,
    artifactHost: ArtifactHost?,
    audioPlaybackController: AudioPlaybackController?,
    blobCache: BlobCache?,
    activeRails: MutableIntState?,
) {
    when (block) {
        is SegmentBlock.Run ->
            // Reasoning with no adjacent call still gets the rail: the same live
            // single-line row while it streams, the same foldable group once settled.
            AssistantToolGroup(
                items = listOf(block),
                isStreaming = message.isStreaming,
                isTail = isTail,
                liveSegmentId = liveSegmentId,
                startedAtMs = block.firstSegment().receivedAtMs,
                reveals = reveals,
                onToolCallClick = onToolCallClick,
                onThoughtClick = onThoughtClick,
                activeRails = activeRails,
            )

        is SegmentBlock.Group -> {
            AssistantToolGroup(
                items = block.items,
                isStreaming = message.isStreaming,
                isTail = isTail,
                liveSegmentId = liveSegmentId,
                startedAtMs = block.firstSegment().receivedAtMs,
                reveals = reveals,
                onToolCallClick = onToolCallClick,
                onThoughtClick = onThoughtClick,
                activeRails = activeRails,
            )
        }

        is SegmentBlock.LinkRow -> {
            // Links that arrive while watched fade in one by one; a replayed or restored row is just there.
            val animate = remember { message.isStreaming }
            ResourceLinkCards(block.links, animate, artifactHost)
            Spacer(modifier = Modifier.height(8.dp))
        }

        is SegmentBlock.Single -> {
            when (block.segment.kind) {
                AssistantSegment.Kind.PLAN -> PlanBubble(block.segment.planEntries.orEmpty())
                AssistantSegment.Kind.CONTENT ->
                    AssistantContent(block.segment, onImageClick, artifactHost, audioPlaybackController, blobCache)
                else -> Unit
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

// Inline so the settled read still invalidates the scope that owns the gate.
@Composable
private inline fun ColumnScope.AssistantProseBlock(
    block: SegmentBlock.Run,
    markdownDocuments: ImmutableMap<String, MarkdownRenderedDocument>,
    isStreaming: Boolean,
    isTail: Boolean,
    reveals: BubbleReveals,
    fileChips: InlineChips?,
    artifactHost: ArtifactHost?,
    transcriptImages: TranscriptImageLoader?,
    noinline quoteSelection: ((String) -> Unit)?,
    onSettle: (Boolean) -> Unit,
) {
    if (block.text.isBlank()) return
    val blockKey = block.key
    AssistantProseRun(
        block = block,
        document = markdownDocuments[blockKey],
        isStreaming = isStreaming,
        isOpen = isTail && isStreaming,
        reveals = reveals,
        fileChips = fileChips,
        artifactHost = artifactHost,
        transcriptImages = transcriptImages,
        quoteSelection = quoteSelection,
    )
    val settled by remember(reveals, blockKey) { derivedStateOf { reveals.isRunSettled(blockKey) } }
    onSettle(settled)
}

/** Renders one prose run and keeps its reveal target current. */
@Composable
private fun ColumnScope.AssistantProseRun(
    block: SegmentBlock.Run,
    document: MarkdownRenderedDocument?,
    isStreaming: Boolean,
    isOpen: Boolean,
    reveals: BubbleReveals,
    fileChips: InlineChips?,
    artifactHost: ArtifactHost?,
    transcriptImages: TranscriptImageLoader?,
    quoteSelection: ((String) -> Unit)?,
) {
    // Keyed by the run's first chunk: MarkdownStateStore caches the whole
    // run's parse under that id, and the key is stable as chunks arrive,
    // so the node survives and the bubble grows instead of resetting
    // every chunk.
    val total = remember(document) { document?.blocks?.sumOf { it.revealLength() } ?: 0 }
    val reveal = reveals.forRun(block.key, startHidden = isStreaming, total)
    SideEffect {
        reveal.target = total
        reveal.isOpen = isOpen
    }
    // Prose only: reasoning rows render through ToolCallGroup, outside this.
    RenderedMarkdown(
        text = block.text,
        document = document,
        reveal = reveal,
        inlineChips = fileChips,
        artifactHost = artifactHost,
        transcriptImages = transcriptImages,
        quoteSelection = quoteSelection,
    )
    Spacer(modifier = Modifier.height(8.dp))
}

/** What closes a turn: the waiting indicator while it is open, its edits once it has ended. */
@Composable
private fun ColumnScope.TurnFooter(
    message: ChatMessage,
    reveals: BubbleReveals,
    showStreamingIndicator: Boolean,
    turnSegments: List<AssistantSegment>?,
    settled: Boolean,
    onToolCallClick: (String) -> Unit,
) {
    if (showStreamingIndicator) {
        val empty = message.segments.isEmpty()
        // Fade only: the live bubble's height spring already carries the size change.
        AnimatedVisibility(
            // A reply that is not streaming shows it only while held for hydration: at once.
            visible = empty || !message.isStreaming || rememberTurnWaiting(message, reveals),
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            StreamingIndicator(
                streamKey = message.id,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
    }

    // The turn's edits, once it has ended and everything above has finished revealing. Null
    // [turnSegments]: a later message continues this turn, and the footer belongs on that one.
    AnimatedVisibility(
        visible = !message.isStreaming && settled && turnSegments != null,
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        TurnChanges(
            segments = turnSegments.orEmpty(),
            turn = message.turn,
            onToolCallClick = onToolCallClick,
            foldsInFlight = reveals.foldsInFlight,
        )
    }
}

/**
 * True while the turn is still open but nothing on screen shows it working: no text revealing, no
 * tool running (its own spinner would), the last item not a thought (it carries its own
 * indicator), and no update for [TURN_QUIET_MS]. Without it, a turn waiting on the model after a
 * tool call reads as finished.
 */
@Composable
private fun rememberTurnWaiting(
    message: ChatMessage,
    reveals: BubbleReveals,
): Boolean {
    val revealing by remember(message) { derivedStateOf { reveals.isRevealing } }
    var quiet by remember { mutableStateOf(false) }
    // Keyed on the message: every chunk and status change is a new instance, restarting the wait.
    LaunchedEffect(message) {
        quiet = false
        delay(TURN_QUIET_MS)
        quiet = true
    }
    val busy =
        message.segments.lastOrNull()?.kind == AssistantSegment.Kind.THOUGHT ||
            message.segments.any {
                it.toolCall?.status == ToolCallStatus.PENDING || it.toolCall?.status == ToolCallStatus.IN_PROGRESS
            }
    return quiet && !revealing && !busy
}

/**
 * The reveal cursors of one bubble's MESSAGE runs, keyed by run key. Plain map: it lives exactly
 * as long as the list item is composed. Text present when it mounts starts fully shown, including
 * an active stream reopened from another chat; later chunks and runs still reveal normally.
 * A run first seen while its message is not streaming stays fully shown, so history never animates.
 */
@Stable
internal class BubbleReveals(
    private val initialTargets: Map<String, Int>,
) {
    private val runs = HashMap<String, RunReveal>()

    fun forRun(
        key: String,
        startHidden: Boolean,
        target: Int,
    ): RunReveal =
        runs.getOrPut(key) {
            RunReveal(startHidden).also { reveal ->
                if (startHidden && key in initialTargets) {
                    reveal.target = initialTargets.getValue(key)
                    reveal.snapToTarget()
                }
                reveal.target = target
            }
        }

    fun isRunSettled(key: String): Boolean = runs.getValue(key).isSettled

    val isRevealing: Boolean
        get() = runs.values.any { !it.isSettled }

    /** Tool groups mid-fold. The bubble's height spring pauses so the fold's own spring is the only one. */
    val foldsInFlight = mutableIntStateOf(0)
}

/**
 * Renders [text] as markdown, fading in each block the parser just created.
 *
 * While the parse is still in flight this falls back to the raw text at body typography. A
 * missing parse is not a reason to render nothing: an unparsed bubble with no fallback
 * measures zero height, so when the parse lands the bubble grows from nothing to full height
 * and shoves every message below it down the viewport.
 *
 * The fallback is plain text, not a fixed-height placeholder, because a guessed height is
 * still wrong: real markdown height varies with the content, so a placeholder that reserves
 * the wrong number of lines jitters just as much. Rendering the text itself means the height
 * is already correct when the parse swaps in, and the swap is then a formatting change within
 * an unchanged line count.
 */
@Composable
internal fun RenderedMarkdown(
    text: String,
    document: MarkdownRenderedDocument?,
    artifactHost: ArtifactHost?,
    transcriptImages: TranscriptImageLoader?,
    quoteSelection: ((String) -> Unit)?,
    inlineChips: InlineChips?,
    modifier: Modifier = Modifier,
    reveal: RunReveal? = null,
) {
    if (reveal != null && reveal.animates) {
        val reducedMotion = rememberReducedMotion()
        LaunchedEffect(reveal) { reveal.run(reducedMotion) }
    }
    if (document != null && document.blocks.isNotEmpty()) {
        MarkdownBlocks(
            blocks = document.blocks,
            artifactHost = artifactHost,
            transcriptImages = transcriptImages,
            quoteSelection = quoteSelection,
            inlineChips = inlineChips,
            modifier = modifier.fillMaxWidth(),
            reveal = reveal?.takeIf { it.animates },
            typography = documentMarkdownTypography(),
        )
    } else if (reveal == null || !reveal.animates) {
        // The parse has not landed yet. Render the text plainly so the bubble occupies its
        // real height now; when the parse arrives the formatting swaps in without the
        // surrounding list having to re-measure. A streaming run renders nothing instead:
        // raw text there would show everything at once, then collapse to the reveal.
        QuoteSelectionContainer(quoteSelection) {
            Text(
                text = text,
                style = documentMarkdownTypography().bodyLarge,
                modifier = modifier.widthIn(max = markdownReadingWidth).fillMaxWidth(),
            )
        }
    }
}

internal const val TOOL_STATUS_SETTLE_MS = 180
private const val TURN_QUIET_MS = 600L
internal const val TOOL_STATUS_MIN_SCALE = 0.6f
internal const val PLAN_TICK_POP_MIN_SCALE = 0.4f

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal val loadingShapes =
    listOf(
        MaterialShapes.Oval,
        MaterialShapes.ClamShell,
        MaterialShapes.Diamond,
        MaterialShapes.VerySunny,
        MaterialShapes.Cookie4Sided,
        MaterialShapes.SoftBurst,
        MaterialShapes.SoftBoom,
        MaterialShapes.Flower,
        MaterialShapes.PuffyDiamond,
        MaterialShapes.Bun,
    )

internal const val LOADING_POLYGON_COUNT = 6
