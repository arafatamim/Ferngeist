package com.tamimarafat.ferngeist.feature.chat.ui

import android.app.ActivityManager
import android.os.Build
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

// One SDK sandbox for the suite: another per Android version runs the test JVM out of memory.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EdgeBlurGateTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun canBlurEdges_onAndroid13_isTrue() {
        setSdk(Build.VERSION_CODES.TIRAMISU)

        assertTrue(canBlurEdges(context))
    }

    @Test
    fun canBlurEdges_belowAndroid13_isFalse() {
        setSdk(Build.VERSION_CODES.S_V2)

        assertFalse(canBlurEdges(context))
    }

    @Test
    fun canBlurEdges_onLowRamDevice_isFalse() {
        shadowOf(context.getSystemService(ActivityManager::class.java)).setIsLowRamDevice(true)

        assertFalse(canBlurEdges(context))
    }

    private fun setSdk(sdk: Int) = ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", sdk)
}
