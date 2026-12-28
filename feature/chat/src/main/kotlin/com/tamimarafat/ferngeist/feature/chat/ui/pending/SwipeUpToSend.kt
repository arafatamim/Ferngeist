package com.tamimarafat.ferngeist.feature.chat.ui.pending

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Lets [content] be flicked upward: released past [sendThreshold], or thrown, it fires [onSend]
 * and carries on up until it has faded out; short of that it springs back. A prompt that is
 * still here [SWIPED_RETURN_MILLIS] later (refused, failed, or waiting for a stopped turn) comes
 * back, so a flick can never hide it for good.
 *
 * [presence] is the bubble's alpha from everything else (entering, leaving, a sideways swipe),
 * given its width in pixels. It shares this layer because an alpha layer clips to its bounds: a
 * second one outside would cut the lifted bubble off.
 *
 * shortcut: it claims every vertical drag, so an overflowing queue scrolls only from its gaps;
 * hand downward drags to the scroll via nestedScroll if that ever bites.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SwipeUpToSend(
    enabled: Boolean,
    presence: (width: Float) -> Float,
    onSend: () -> Unit,
    content: @Composable () -> Unit,
) {
    val offset = remember { Animatable(0f) }
    var released by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val threshold = with(density) { sendThreshold.toPx() }
    val throwVelocity = with(density) { sendVelocity.toPx() }
    val fadeOut = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val springBack = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val dragState =
        rememberDraggableState { delta ->
            val from = offset.value
            val to = (from + delta).coerceAtMost(0f)
            if (from > -threshold && to <= -threshold) {
                haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
            }
            // Undispatched, so the next delta of the same frame reads this one's offset.
            scope.launch(start = CoroutineStart.UNDISPATCHED) { offset.snapTo(to) }
        }
    Box(
        modifier =
            Modifier
                .graphicsLayer {
                    translationY = offset.value
                    val travelled = -offset.value / (threshold * FADED_AT_THRESHOLDS)
                    alpha = presence(size.width) * (1f - travelled).coerceIn(0f, 1f)
                }.draggable(
                    state = dragState,
                    orientation = Orientation.Vertical,
                    enabled = enabled && !released,
                    onDragStopped = { velocity ->
                        val sends = offset.value <= -threshold || velocity <= -throwVelocity
                        released = sends
                        // On the composition's scope: sending disables this drag, which must not end the fade.
                        scope.launch {
                            if (sends) {
                                onSend()
                                offset.animateTo(minOf(offset.value, -threshold * FADED_AT_THRESHOLDS), fadeOut)
                                delay(SWIPED_RETURN_MILLIS)
                            }
                            offset.animateTo(0f, springBack)
                            released = false
                        }
                    },
                ),
    ) { content() }
}

/** How long a swiped-away prompt may stay out of sight before it returns, if it is still pending. */
internal const val SWIPED_RETURN_MILLIS = 1000L

private val sendThreshold = 56.dp

/** Per second. A deliberate throw: a send may stop the running turn, so a slow release must not count. */
private val sendVelocity = 800.dp

/** Travel, in thresholds, at which the bubble is fully faded: half gone when a release would send. */
private const val FADED_AT_THRESHOLDS = 2f
