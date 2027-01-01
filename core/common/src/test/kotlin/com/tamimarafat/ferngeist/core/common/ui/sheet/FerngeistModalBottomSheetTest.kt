package com.tamimarafat.ferngeist.core.common.ui.sheet

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FerngeistModalBottomSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private var bodyHeight by mutableStateOf(300.dp)
    private var clicks = 0
    private lateinit var sheet: SheetState

    @Test
    fun `a sheet resized during a drag still takes taps after the finger lifts`() {
        dragAndResize()
        compose.onNodeWithTag(BODY).performTouchInput { up() }
        settle()

        compose.onNodeWithText(ROW).performClick()
        compose.waitForIdle()

        assertEquals(1, clicks)
    }

    @Test
    fun `a sheet resized during a drag stays under a finger that is still down`() {
        dragAndResize()
        val held = sheet.requireOffset()

        settle()

        assertEquals(held, sheet.requireOffset(), 0f)
    }

    /** Puts a finger on the sheet, drags it down, and changes the sheet's height mid-drag. */
    private fun dragAndResize() {
        compose.setContent {
            sheet =
                rememberBottomSheetState(
                    initialValue = SheetValue.Hidden,
                    enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
                )
            FerngeistModalBottomSheet(onDismissRequest = {}, sheetState = sheet) {
                Button(onClick = { clicks++ }) { Text(ROW) }
                Box(Modifier.testTag(BODY).fillMaxWidth().height(bodyHeight))
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(BODY).performTouchInput {
            down(center)
            moveBy(Offset(0f, DRAG_PX))
        }
        compose.waitForIdle()
        bodyHeight = 350.dp
        compose.waitForIdle()
    }

    private fun settle() {
        compose.mainClock.advanceTimeBy(SETTLE_MS)
        compose.waitForIdle()
    }

    private companion object {
        const val ROW = "Row"
        const val BODY = "body"
        const val DRAG_PX = 40f
        const val SETTLE_MS = 2_000L
    }
}
