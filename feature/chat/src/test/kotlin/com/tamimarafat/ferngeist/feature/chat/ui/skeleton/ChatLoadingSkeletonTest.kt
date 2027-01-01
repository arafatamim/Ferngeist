package com.tamimarafat.ferngeist.feature.chat.ui.skeleton

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChatLoadingSkeletonTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the skeleton reports the replay's progress once there is a total`() {
        var percent by mutableStateOf<Int?>(null)
        compose.setContent { ChatLoadingSkeleton(listTopPadding = 0.dp, percent = percent) }
        val skeleton = compose.onNodeWithContentDescription("Loading transcript")
        skeleton.assertRangeInfoEquals(ProgressBarRangeInfo.Indeterminate)

        percent = 40

        skeleton.assertRangeInfoEquals(ProgressBarRangeInfo(0.4f, 0f..1f))
    }
}
