package com.vaultx.explorer.ui

import android.app.Application
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MotionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `a screen shows what it loaded only after it has slid in`() {
        val loaded = MutableStateFlow("Loading")
        var open by mutableStateOf(false)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            AnimatedVisibility(open, enter = ScreenMotion(rightToLeft = false).enter) {
                CompositionLocalProvider(LocalScreen provides this) { Text(loaded.collectWhenStill().value) }
            }
        }
        compose.runOnUiThread {
            open = true
            Snapshot.sendApplyNotifications()
        }
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        compose.runOnUiThread { loaded.value = "12 files" }
        compose.mainClock.advanceTimeBy(Motion.SCREEN / 2L)
        compose.onNodeWithText("Loading").assertExists()

        compose.mainClock.advanceTimeBy(Motion.SCREEN.toLong())
        compose.onNodeWithText("12 files").assertExists()
    }

    @Test fun `a panel that slides away keeps its content but ignores taps`() {
        var value by mutableStateOf<String?>("Delete 2 files")
        var taps = 0
        compose.setContent {
            Box { SlidingPanel(value) { text -> Box(Modifier.size(200.dp, 80.dp).clickable { taps++ }) { Text(text) } } }
        }
        compose.onNodeWithText("Delete 2 files").performTouchInput { click() }
        assertEquals(1, taps)

        compose.mainClock.autoAdvance = false
        compose.runOnUiThread {
            value = null
            // With the clock stopped, nothing else tells Compose about the change.
            Snapshot.sendApplyNotifications()
        }
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        compose.onNodeWithText("Delete 2 files").performTouchInput { click() }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertEquals(1, taps)
        compose.onNodeWithText("Delete 2 files").assertDoesNotExist()
    }
}
