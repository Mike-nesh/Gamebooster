package com.thapp.gamebooster.ui.components

import com.thapp.gamebooster.R
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.thapp.gamebooster.ui.theme.GameBoosterTheme

@Composable
@Suppress("FunctionNaming")
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    dismissLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title) },
        text = { Text(text = message) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(text = confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = dismissLabel)
            }
        },
    )
}

@Preview
@Composable
@Suppress("FunctionNaming", "UnusedPrivateMember")
private fun ConfirmDialogPreview() {
    GameBoosterTheme {
        ConfirmDialog(
            title = stringResource(R.string.screen_confirm_action),
            message = stringResource(R.string.screen_temporary_system_change),
            confirmLabel = stringResource(R.string.screen_confirm_action),
            dismissLabel = stringResource(R.string.screen_cancel),
            onConfirm = {},
            onDismiss = {},
        )
    }
}
