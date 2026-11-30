package com.thapp.gamebooster.ui.permissions

import androidx.annotation.StringRes
import com.thapp.gamebooster.R

data class WirelessDebugStep(
    val order: Int,
    @param:StringRes val titleRes: Int,
    @param:StringRes val descriptionRes: Int,
)

object WirelessDebugGuide {
    fun steps(): List<WirelessDebugStep> = listOf(
        WirelessDebugStep(1, R.string.debug_developer_title, R.string.debug_developer_description),
        WirelessDebugStep(2, R.string.debug_wireless_title, R.string.debug_wireless_description),
        WirelessDebugStep(3, R.string.debug_pair_title, R.string.debug_pair_description),
        WirelessDebugStep(4, R.string.debug_authorize_title, R.string.debug_authorize_description),
    )
}
