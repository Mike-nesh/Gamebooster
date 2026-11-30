package com.thapp.gamebooster.ui.permissions

import com.thapp.gamebooster.R
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.thapp.gamebooster.ui.design.ActionButton
import com.thapp.gamebooster.ui.design.BoosterPanel
import com.thapp.gamebooster.ui.design.StatusPill
import com.thapp.gamebooster.ui.theme.BoosterAmber
import com.thapp.gamebooster.ui.theme.BoosterGreen
import com.thapp.gamebooster.ui.theme.TextSecondary

@Composable
@Suppress("FunctionNaming")
fun PermissionItem(item: PermissionUiModel, onOpenSystemSettings: (PermissionId) -> Unit,
    modifier: Modifier = Modifier) {
    val granted = item.status == PermissionStatus.GRANTED
    val label = when (item.status) {
        PermissionStatus.GRANTED -> stringResource(R.string.screen_granted)
        PermissionStatus.NOT_GRANTED -> stringResource(R.string.screen_not_granted)
        PermissionStatus.NOT_AVAILABLE -> stringResource(R.string.screen_unavailable)
        PermissionStatus.REQUIRES_USER_ACTION -> stringResource(R.string.screen_attention_needed)
    }
    BoosterPanel(modifier) {
        StatusPill(label, if (granted) BoosterGreen else BoosterAmber)
        Text(stringResource(item.titleRes), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(item.descriptionRes), color = TextSecondary, style = MaterialTheme.typography.bodyMedium)
        ActionButton(if (granted) stringResource(R.string.screen_review_permission) else stringResource(R.string
            .screen_open_settings), { onOpenSystemSettings(item.id) },
            enabled = item.canOpenSystemSettings, secondary = granted)
    }
}
