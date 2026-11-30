package com.thapp.gamebooster.ui.tools

import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test

class SimpleComposeSmokeTest {
    @get:Rule val rule = createComposeRule()

    @Test fun simpleTextRenders() {
        rule.setContent { Text("COMPOSE_SMOKE") }
        rule.onNodeWithText("COMPOSE_SMOKE").assertExists()
    }
}
