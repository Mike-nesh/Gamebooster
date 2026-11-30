package com.thapp.gamebooster.ui.components

import com.thapp.gamebooster.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.thapp.gamebooster.compat.model.FeatureSupport
import com.thapp.gamebooster.ui.theme.BoosterAmber
import com.thapp.gamebooster.ui.theme.BoosterGreen
import com.thapp.gamebooster.ui.theme.BoosterRed
import com.thapp.gamebooster.ui.theme.GameBoosterTheme
import com.thapp.gamebooster.ui.theme.TextDisabledDark

@Composable
@Suppress("FunctionNaming")
fun FeatureSupportBadge(
    support: FeatureSupport,
    modifier: Modifier = Modifier,
) {
    val (label, color) = badgeStyle(support)

    Text(
        text = stringResource(label),
        style = MaterialTheme.typography.labelLarge,
        color = Color.Black,
        modifier = modifier
            .background(
                color = color,
                shape = RoundedCornerShape(6.dp),
            )
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

private fun badgeStyle(support: FeatureSupport): Pair<Int, Color> {
    return when (support) {
        FeatureSupport.SUPPORTED -> R.string.diagnostic_supported to BoosterGreen
        FeatureSupport.REQUIRES_SHELL -> R.string.diagnostic_requires_shell to BoosterAmber
        FeatureSupport.REQUIRES_ROOT -> R.string.diagnostic_requires_root to BoosterRed
        FeatureSupport.OEM_ONLY -> R.string.diagnostic_oem_only to BoosterAmber
        FeatureSupport.NOT_SUPPORTED -> R.string.diagnostic_unsupported to BoosterRed
        FeatureSupport.UNVERIFIED -> R.string.diagnostic_unverified to TextDisabledDark
    }
}

@Preview
@Composable
@Suppress("FunctionNaming", "UnusedPrivateMember")
private fun FeatureSupportBadgePreview() {
    GameBoosterTheme {
        FeatureSupportBadge(support = FeatureSupport.SUPPORTED)
    }
}
