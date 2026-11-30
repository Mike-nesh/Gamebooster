package com.thapp.gamebooster.ui.adaptive

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 34, 37])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
class GameboosterAdaptivePanelTest {
    @get:Rule val composeRule = createComposeRule()

    @Test fun compactCanClickAdb() {
        var clicked = false
        composeRule.setContent {
            MaterialTheme {
                GameboosterAdaptivePanel(
                    WindowSizeClass.calculateFromSize(DpSize(360.dp, 720.dp)),
                    openGames = {}, openAdb = { clicked = true }, openVpn = {},
                )
            }
        }
        composeRule.onNodeWithTag("adb_action").assertExists().performClick()
        assertTrue(clicked)
    }

    @Test fun tabletHasVpnAction() {
        composeRule.setContent {
            MaterialTheme {
                GameboosterAdaptivePanel(
                    WindowSizeClass.calculateFromSize(DpSize(900.dp, 720.dp)),
                    openGames = {}, openAdb = {}, openVpn = {},
                )
            }
        }
        composeRule.onNodeWithTag("vpn_action").assertExists()
    }
}
