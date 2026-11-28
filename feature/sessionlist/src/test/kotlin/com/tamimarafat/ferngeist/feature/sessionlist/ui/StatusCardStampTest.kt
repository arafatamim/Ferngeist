package com.tamimarafat.ferngeist.feature.sessionlist.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.tamimarafat.ferngeist.core.common.ui.chat.StatusCardBody
import com.tamimarafat.ferngeist.core.model.TurnStatus
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StatusCardStampTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun finishedDot_holdsStampAboveRestUntilItCanEaseBack() {
        val status = mutableStateOf(TurnStatus.UNKNOWN)
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp).height(72.dp), contentAlignment = Alignment.Center) {
                    StatusCardBody(
                        status = status.value,
                        headline = { Text("Sleep 15s", style = MaterialTheme.typography.titleMedium) },
                        supporting = null,
                        stamp = { Text("now", style = MaterialTheme.typography.labelMedium) },
                    )
                }
            }
        }
        val restingTop = stampTop()

        compose.runOnIdle { status.value = TurnStatus.FINISHED }
        val raisedTop = stampTop()
        assertTrue("The dot should hold the timestamp above rest: $raisedTop vs $restingTop", raisedTop < restingTop)

        compose.mainClock.autoAdvance = false
        compose.runOnIdle { status.value = TurnStatus.UNKNOWN }
        val tops =
            List(100) {
                compose.mainClock.advanceTimeByFrame()
                stampTop()
            }
        assertTrue("The stamp should ease down", tops.any { it > raisedTop && it < restingTop })
        assertTrue("The stamp should return to its resting height", tops.last() == restingTop)
    }

    private fun stampTop(): Float =
        compose
            .onNodeWithText("now")
            .fetchSemanticsNode()
            .boundsInRoot.top
}
