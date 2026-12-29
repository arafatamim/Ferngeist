package com.tamimarafat.ferngeist.feature.chat.ui.flight

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.drawText
import com.tamimarafat.ferngeist.feature.chat.ui.userBubbleShape
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Holds [clientId]'s bubble where a flight can land. [waits] marks the pending strip's copy, which is
 * also where the next flight leaves from.
 */
@Composable
internal fun PromptLanding(
    flights: PromptFlights?,
    clientId: String?,
    waits: Boolean,
    content: @Composable () -> Unit,
) {
    // Decided once, as the bubble first shows: history never flies, so it takes no layer.
    val tracked =
        remember(flights, clientId) {
            flights != null && clientId != null && (waits || flights.expects(clientId))
        }
    val landing =
        if (tracked && flights != null && clientId != null) {
            val layer = rememberGraphicsLayer()
            val spot = remember(flights, clientId, layer) { PromptSpot(layer, waits) }
            DisposableEffect(spot) { onDispose { flights.leave(clientId, spot) } }
            Modifier.landing(flights, clientId, spot)
        } else {
            Modifier
        }
    Box(landing) { content() }
}

private fun Modifier.landing(
    flights: PromptFlights,
    clientId: String,
    spot: PromptSpot,
): Modifier =
    onGloballyPositioned { flights.place(clientId, spot, it) }
        .drawWithContent {
            val flight = flights.flightOf(clientId)
            if (flight == null) {
                drawContent()
            } else if (flight.spot === spot) {
                spot.layer.record { this@drawWithContent.drawContent() }
            }
        }

/** Draws the prompts in flight, over the transcript and the composer. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PromptFlightOverlay(
    flights: PromptFlights,
    modifier: Modifier = Modifier,
) {
    val spatial = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val fill = MaterialTheme.colorScheme.primaryContainer
    val ink = MaterialTheme.colorScheme.onPrimaryContainer
    flights.flying.forEach { flight ->
        key(flight) {
            LaunchedEffect(flight) {
                launch { flight.tint.animateTo(1f, effects) }
                flight.progress.animateTo(FLIGHT_END, spatial)
                flights.land(flight)
            }
        }
    }
    flights.held.forEach { departure ->
        key(departure) {
            LaunchedEffect(departure) {
                launch { departure.fill.animateTo(1f, effects) }
                delay(HOLD_MILLIS)
                flights.release(departure)
            }
        }
    }
    Spacer(
        modifier
            .onPlaced { flights.overlay = it }
            .drawBehind {
                val overlay = flights.overlay ?: return@drawBehind
                val _ = flights.moves
                flights.held.forEach { departure ->
                    drawBubble(departure.boundsIn(overlay), fill, departure.fill.value) {
                        drawText(departure.text, ink, departure.textOffset)
                    }
                }
                flights.flying.forEach { drawFlight(it, it.boundsIn(overlay), fill, ink) }
            },
    )
}

/** The container morphs between the two outlines while the sent text gives way to the bubble's own. */
private fun DrawScope.drawFlight(
    flight: PromptFlight,
    bounds: Rect,
    fill: Color,
    ink: Color,
) {
    val tint = flight.tint.value.coerceIn(0f, 1f)
    // The fill first, then the text on it: fading both at once shows the bubble's own fill as a second tone.
    val filled = maxOf(tint * FILL_LEAD, flight.departure?.fill?.value ?: 0f)
    val swapped = ((tint * FILL_LEAD - 1f) / (FILL_LEAD - 1f)).coerceAtLeast(0f)
    val layer = flight.spot.layer
    // A chip's label sits at its end, behind the icon; the composer's text starts at the start.
    val layerX = if (flight.departure?.source?.box == null) 0f else bounds.width - layer.size.width
    drawBubble(bounds, fill, filled) {
        flight.departure?.let { drawText(it.text, ink, it.textOffset, alpha = 1f - swapped) }
        layer.alpha = swapped
        translate(left = layerX) { drawLayer(layer) }
    }
}

private fun DrawScope.drawBubble(
    bounds: Rect,
    fill: Color,
    alpha: Float,
    content: DrawScope.() -> Unit,
) {
    val path = Path().apply { addOutline(userBubbleShape.createOutline(bounds.size, layoutDirection, this@drawBubble)) }
    translate(bounds.left, bounds.top) {
        clipPath(path) {
            drawRect(fill, size = bounds.size, alpha = alpha.coerceIn(0f, 1f))
            content()
        }
    }
}

private const val FILL_LEAD = 3f

/** Longer than the pending strip waits before it shows a stuck prompt, which then takes over. */
private const val HOLD_MILLIS = 500L
