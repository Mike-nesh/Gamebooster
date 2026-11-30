package com.thapp.gamebooster.ui.tools

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.thapp.gamebooster.ui.theme.GameBoosterTheme
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.R
import org.junit.Rule
import org.junit.Test

class ToolsScreenInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun toolsScreenRendersMainSections() {
        composeRule.setContent {
            GameBoosterTheme(darkTheme = true) {
                WorkspaceSettingsScreen(
                    uiState = ToolsUiState(hasOverlayPermission = true, overlayRunning = false),
                    onIntent = {},
                )
            }
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        composeRule.onNodeWithText(context.getString(R.string.workspace_preferences)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.screen_floating_monitor)).assertIsDisplayed()
    }
}
