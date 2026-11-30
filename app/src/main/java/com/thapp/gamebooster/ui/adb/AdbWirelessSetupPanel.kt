package com.thapp.gamebooster.ui.adb

import androidx.compose.runtime.Composable
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel

/** Legacy entry point delegates to the one notification-only pairing flow. */
@Composable
@Suppress("FunctionNaming")
fun AdbWirelessSetupPanel(
    viewModel: AdbWirelessSetupViewModel = hiltViewModel(),
) {
    AdbWirelessRoute(viewModel)
}
