package com.tamimarafat.ferngeist.feature.chat.ui.flight

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Carries a sent prompt from where it was sent (the composer's text, a suggested reply, its place in
 * the pending strip) to the bubble that shows it next, by client id. In flight the bubble is drawn by
 * [PromptFlightOverlay] alone: in place it would be under the composer it lifts out of.
 */
@Stable
internal class PromptFlights {
    /** False with system animations off: every bubble then appears in place. */
    var enabled = true

    val composer = PromptSource()

    var overlay: LayoutCoordinates? = null

    private val airborne = mutableStateMapOf<String, PromptFlight>()
    val flying: Collection<PromptFlight> get() = airborne.values

    private val departures = mutableStateMapOf<String, Departure>()

    /** Sent text whose bubble has yet to show: its field is cleared by now, so the overlay holds it in view. */
    val held: List<Departure> get() = departures.values.filter { it.source.box == null }

    /** Bumped as a flight's ends move, so the overlay follows them on frames its springs do not draw. */
    var moves by mutableIntStateOf(0)
        private set

    private val waiting = HashMap<String, PromptSpot>()
    private var staged: Departure? = null

    /** Notes where the reply about to be sent stands; the send itself only carries its text. */
    fun stage(source: PromptSource) {
        staged = source.departure()
    }

    fun release(departure: Departure) {
        departures.entries.removeAll { it.value === departure }
    }

    fun takeStaged(): Departure? = staged.also { staged = null }

    fun depart(
        clientId: String,
        from: Departure?,
    ) {
        departures.entries.removeAll { it.value.stale }
        if (from != null) departures[clientId] = from
    }

    fun departDraft(clientId: String) {
        val departure = composer.departure()
        composer.lifted = departure != null
        depart(clientId, departure)
    }

    /** Whether [clientId]'s bubble would arrive from somewhere, as opposed to being history. */
    fun expects(clientId: String): Boolean = clientId in departures || clientId in waiting

    fun flightOf(clientId: String): PromptFlight? = airborne[clientId]

    /** Not before the bubble's own fill shows, or the chip's outline would blink out first. */
    fun hides(source: PromptSource): Boolean =
        airborne.values.any { it.departure?.source === source && it.tint.value > 0f }

    /** Called on every placement of [spot]; the first one starts its flight. */
    fun place(
        clientId: String,
        spot: PromptSpot,
        coordinates: LayoutCoordinates,
    ) {
        spot.coordinates = coordinates
        if (airborne.isNotEmpty()) moves++
        if (spot.placed) return
        spot.placed = true
        val flight = if (enabled) takeOff(clientId, spot) else null
        departures.remove(clientId)
        if (spot.waits) waiting[clientId] = spot
        if (flight != null) airborne[clientId] = flight
    }

    fun leave(
        clientId: String,
        spot: PromptSpot,
    ) {
        if (waiting[clientId] === spot) waiting.remove(clientId)
        if (airborne[clientId]?.spot === spot) airborne.remove(clientId)
    }

    fun land(flight: PromptFlight) {
        airborne.entries.removeAll { it.value === flight }
    }

    private fun takeOff(
        clientId: String,
        spot: PromptSpot,
    ): PromptFlight? {
        val overlay = overlay?.takeIf { it.isAttached } ?: return null
        val departure = departures[clientId]?.takeUnless { it.stale }
        val from =
            departure?.boundsIn(overlay)
                ?: airborne[clientId]?.boundsIn(overlay)
                ?: waiting[clientId]?.boundsIn(overlay)
        return from?.let { PromptFlight(it, departure, spot) }
    }
}

/** What a prompt lifts off from. [box] is its outline; without one the text's own bounds stand in. */
internal class PromptSource {
    var box: LayoutCoordinates? = null
    var text: LayoutCoordinates? = null
    var layout: TextLayoutResult? = null
    var scrollPx: () -> Int = { 0 }

    /** Its text is on its way out: a hint must not show through the space it leaves. */
    var lifted by mutableStateOf(false)

    /** Null when there is no text on screen to lift, as for a prompt of attachments alone. */
    fun departure(): Departure? {
        val text = text?.takeIf { it.isAttached } ?: return null
        val layout = layout?.takeIf { it.layoutInput.text.isNotBlank() } ?: return null
        val textAt = text.positionOnScreen()
        val bounds =
            box?.takeIf { it.isAttached }?.let { Rect(it.positionOnScreen(), it.size.toSize()) }
                ?: layout.bubbleBounds(textAt, text.size.height)
        return Departure(this, bounds, layout, textAt - bounds.topLeft - Offset(0f, scrollPx().toFloat()))
    }
}

/** The bubble that would wrap this text where it stands, [visibleHeight] of it showing. */
private fun TextLayoutResult.bubbleBounds(
    textAt: Offset,
    visibleHeight: Int,
): Rect =
    with(layoutInput.density) {
        val inset = Offset(bubbleInsetX.toPx(), bubbleInsetY.toPx())
        val width = (0 until lineCount).maxOf { getLineRight(it) }
        Rect(
            textAt - inset,
            Size(
                width + 2 * inset.x,
                minOf(getLineBottom(lineCount - 1), visibleHeight.toFloat()) + 2 * inset.y,
            ),
        )
    }

/** A [PromptSource] at the moment of sending, in screen pixels: the composer closes right after. */
internal class Departure(
    val source: PromptSource,
    bounds: Rect,
    val text: TextLayoutResult,
    val textOffset: Offset,
) {
    var bounds: Rect = bounds
        private set

    /** The bubble's fill, as far as it came in while the text was held. */
    val fill = Animatable(0f)

    private val sentAt = TimeSource.Monotonic.markNow()

    /** Follows a source that is still on screen: a chip scrolls with the transcript as its prompt leaves. */
    fun boundsIn(overlay: LayoutCoordinates): Rect {
        source.box?.takeIf { it.isAttached }?.let { bounds = Rect(it.positionOnScreen(), it.size.toSize()) }
        return bounds.translate(-overlay.positionOnScreen())
    }

    /** A bubble that first shows long after the send (scrolled to, say) did not just come from here. */
    val stale: Boolean get() = sentAt.elapsedNow() > departureLife
}

/** One bubble a prompt can fly to. A [waits] one is the pending strip's, which it flies on from. */
internal class PromptSpot(
    val layer: GraphicsLayer,
    val waits: Boolean,
) {
    var coordinates: LayoutCoordinates? = null
    var placed = false

    fun boundsIn(overlay: LayoutCoordinates): Rect? =
        coordinates?.takeIf { it.isAttached }?.let { overlay.localBoundingBoxOf(it, clipBounds = false) }
}

internal class PromptFlight(
    private val from: Rect,
    val departure: Departure?,
    val spot: PromptSpot,
) {
    /** Runs to [FLIGHT_END], not 1: a spring stops within 0.01, which over a screen is a visible hop. */
    val progress = Animatable(0f)

    /** From the source's look to the bubble's; one that leaves the strip is a bubble already. */
    val tint = Animatable(if (departure == null) 1f else 0f)

    /** Aims at the bubble's live position: the transcript is still gliding while the prompt flies. */
    fun boundsIn(overlay: LayoutCoordinates): Rect =
        (departure?.boundsIn(overlay) ?: from).let { start ->
            spot.boundsIn(overlay)?.let { lerp(start, it, progress.value / FLIGHT_END) } ?: start
        }
}

internal const val FLIGHT_END = 100f

private val departureLife = 2.seconds

/** The user bubble's text padding. */
private val bubbleInsetX = 14.dp
private val bubbleInsetY = 10.dp
