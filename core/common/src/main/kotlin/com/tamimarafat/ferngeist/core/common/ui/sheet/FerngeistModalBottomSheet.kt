package com.tamimarafat.ferngeist.core.common.ui.sheet

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

// Longer than a spring's overshoot, where a fling holds the offset still while it is still running.
private const val STUCK_AFTER_MS = 400L

/**
 * [ModalBottomSheet] that recovers from a Compose foundation bug: when the sheet's height changes
 * during a drag or fling, `isAnimationRunning` stays true after the gesture, and the sheet then
 * consumes every press, so nothing in it can be tapped. Use this for every modal sheet.
 *
 * Still broken in foundation 1.14.0-alpha03. To check a newer version, point the tap test in
 * `FerngeistModalBottomSheetTest` at plain [ModalBottomSheet]; once it passes, delete this wrapper.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FerngeistModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden),
    containerColor: Color = BottomSheetDefaults.ContainerColor,
    content: @Composable ColumnScope.() -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    // On the handle and the content: `modifier` stays where the sheet was before it slid into place.
    val trackPress =
        Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    pressed = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
                }
            }
        }
    LaunchedEffect(sheetState) {
        snapshotFlow {
            val suspect = sheetState.isAnimationRunning && !pressed && sheetState.currentValue != SheetValue.Hidden
            if (suspect) sheetState.requireOffset() else null
        }.collectLatest { restingOffset ->
            if (restingOffset == null) return@collectLatest
            delay(STUCK_AFTER_MS)
            // On the effect's scope: the reset can move the offset, which would cancel it here.
            launch { sheetState.resettle() }
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        containerColor = containerColor,
        dragHandle = { Box(trackPress) { BottomSheetDefaults.DragHandle() } },
    ) {
        Column(modifier = trackPress, content = content)
    }
}

/** Animating to where the sheet already rests is the only public way to clear the stale flag. */
@OptIn(ExperimentalMaterial3Api::class)
private suspend fun SheetState.resettle() {
    if (currentValue == SheetValue.PartiallyExpanded) partialExpand() else expand()
}
