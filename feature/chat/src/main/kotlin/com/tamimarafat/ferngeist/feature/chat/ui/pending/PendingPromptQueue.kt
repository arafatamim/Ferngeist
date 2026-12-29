package com.tamimarafat.ferngeist.feature.chat.ui.pending

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.core.model.ChatMessage
import com.tamimarafat.ferngeist.core.model.MessageDeliveryStatus
import com.tamimarafat.ferngeist.feature.chat.ui.UserMessageBubble
import com.tamimarafat.ferngeist.feature.chat.ui.audio.AudioPlaybackController
import com.tamimarafat.ferngeist.feature.chat.ui.flight.PromptFlights
import com.tamimarafat.ferngeist.feature.chat.ui.flight.PromptLanding
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Prompts the agent has not taken yet, pinned above the composer in send order. Each flies on
 * to the transcript when its echo lands there. With [sendsNow] a new prompt is about to do that anyway,
 * so it is not shown here unless that takes a while. Swiping one sideways drops it; swiping one up
 * force-sends it. Neither works mid-send.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PendingPromptQueue(
    messages: List<ChatMessage>,
    sendsNow: Boolean,
    onRetryMessage: (String) -> Unit,
    onForceSendMessage: (String) -> Unit,
    onRemoveMessage: (String) -> Unit,
    onRestingHeight: (Int) -> Unit,
    audioPlaybackController: AudioPlaybackController?,
    quoteSelection: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    flights: PromptFlights? = null,
) {
    val restored = remember { messages.mapTo(HashSet()) { it.pendingId } }
    var shown by remember { mutableStateOf(messages) }
    val rows = withLeaving(shown, messages)
    SideEffect { shown = rows }

    // Counts only prompts still pending, at full height: it becomes list padding, and a per-frame
    // height recomposed the chat screen and moved the runway glide's target on every send.
    val heights = remember { mutableStateMapOf<String, Int>() }
    val density = LocalDensity.current
    val gap = with(density) { promptGap.roundToPx() }
    val maxHeight = with(density) { pendingQueueMaxHeight.roundToPx() }
    val contentHeight = messages.sumOf { message -> heights[message.pendingId]?.plus(gap) ?: 0 }
    val restingHeight = minOf(contentHeight, maxHeight)
    SideEffect(restingHeight) { onRestingHeight(restingHeight) }

    val scroll = rememberScrollState()
    val sizeSpec = MaterialTheme.motionScheme.defaultSpatialSpec<IntSize>()
    Column(
        modifier =
            modifier
                .widthIn(max = 720.dp)
                .fillMaxWidth()
                .heightIn(max = pendingQueueMaxHeight)
                // Only when it overflows: a scroll clips, and would cut a bubble off as it is flicked up.
                .then(if (contentHeight > maxHeight) Modifier.verticalScroll(scroll) else Modifier)
                .wrapContentHeight(Alignment.Bottom, unbounded = true)
                .padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.End,
    ) {
        rows.forEach { message ->
            val id = message.pendingId
            key(id) {
                val pending = messages.any { it.pendingId == id }
                val waits = remember { waitsHere(message, sendsNow) || id in restored }
                val shows = waits || rememberOverdue() || message.status == MessageDeliveryStatus.FAILED
                val visibility = remember { MutableTransitionState(id in restored) }
                visibility.targetState = pending && shows
                AnimatedVisibility(
                    visibleState = visibility,
                    // Unclipped, like the strip: the bubble may still be flying out of its row.
                    enter = expandVertically(sizeSpec, clip = false),
                    exit = shrinkVertically(sizeSpec, clip = false),
                ) {
                    SwipeablePrompt(
                        message = message,
                        pending = pending,
                        onForceSend = { onForceSendMessage(id) },
                        onRemove = { onRemoveMessage(id) },
                    ) {
                        Box(Modifier.animateContentSize(sizeSpec).onSizeChanged { heights[id] = it.height }) {
                            PromptLanding(flights, id, waits = true) {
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
                val left = !pending && visibility.isIdle && !visibility.currentState
                SideEffect(left) {
                    if (left) {
                        shown = shown.filterNot { it.pendingId == id }
                        heights.remove(id)
                    }
                }
            }
        }
    }
}

/** A prompt already sending when first seen skipped the queue as well. */
private fun waitsHere(
    message: ChatMessage,
    sendsNow: Boolean,
): Boolean = !sendsNow && message.status != MessageDeliveryStatus.SENDING

/** True once a prompt that should have left at once is still here after [STRIP_GRACE_MILLIS]. */
@Composable
private fun rememberOverdue(): Boolean {
    var overdue by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(STRIP_GRACE_MILLIS)
        overdue = true
    }
    return overdue
}

/** One prompt with its two swipes; both give it back if it stays pending. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AnimatedVisibilityScope.SwipeablePrompt(
    message: ChatMessage,
    pending: Boolean,
    onForceSend: () -> Unit,
    onRemove: () -> Unit,
    content: @Composable () -> Unit,
) {
    val dismiss = rememberSwipeToDismissBoxState()
    val scope = rememberCoroutineScope()
    val fadeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val visible by transition.animateFloat({ fadeSpec }, label = "PendingPromptAlpha") {
        if (it == EnterExitState.Visible) 1f else 0f
    }
    SwipeToDismissBox(
        state = dismiss,
        backgroundContent = {},
        modifier = Modifier.padding(bottom = promptGap),
        gesturesEnabled = pending && message.status != MessageDeliveryStatus.SENDING,
        onDismiss = {
            onRemove()
            // A prompt that started sending under the swipe is not dropped, so its bubble returns.
            scope.launch {
                delay(SWIPED_RETURN_MILLIS)
                dismiss.reset()
            }
        },
    ) {
        SwipeUpToSend(
            enabled = pending && message.status == MessageDeliveryStatus.QUEUED,
            // The box is as wide as the bubble and drops it one width away: gone by then, not cut there.
            presence = { width -> visible * (1f - dismiss.travel() / width.coerceAtLeast(1f)).coerceIn(0f, 1f) },
            onSend = onForceSend,
            content = content,
        )
    }
}

/** Pixels swiped sideways. Semantics read the layer before layout, when the state has no offset yet. */
private fun SwipeToDismissBoxState.travel(): Float =
    if (dismissDirection == SwipeToDismissBoxValue.Settled) 0f else abs(requireOffset())

/** [current], with the prompts only [shown] still holds kept in their places while they fade out. */
internal fun withLeaving(
    shown: List<ChatMessage>,
    current: List<ChatMessage>,
): List<ChatMessage> {
    val live = current.associateBy { it.pendingId }
    val known = shown.mapTo(HashSet()) { it.pendingId }
    return shown.map { live[it.pendingId] ?: it } + current.filterNot { it.pendingId in known }
}

private val ChatMessage.pendingId: String get() = clientId ?: id

private val pendingQueueMaxHeight = 200.dp
private val promptGap = 8.dp
private const val PENDING_PROMPT_MAX_LINES = 3
private const val STRIP_GRACE_MILLIS = 300L
