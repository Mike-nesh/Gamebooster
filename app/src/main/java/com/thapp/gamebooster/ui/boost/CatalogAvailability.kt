package com.thapp.gamebooster.ui.boost

import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.core.result.VerificationStatus
import com.thapp.gamebooster.ui.boost.catalog.ActionLevelFilter
import com.thapp.gamebooster.ui.boost.catalog.CatalogActionItem

/** Orders known requirements; it does not certify hardware from a missing block reason. */
internal fun CatalogActionItem.availableForSelection(state: BoostContract.State): Boolean {
    if (blockReason != null || (requiresGame && state.packageName == "com.thapp.gamebooster.default")) return false
    if (number == 27 && state.supportedRefreshRates.isEmpty()) return false
    if (state.actionReportsByNumber[number]?.verification == VerificationStatus.NOT_SUPPORTED) return false
    return when (level) {
        ActionLevelFilter.NORMAL -> true
        ActionLevelFilter.ROOT -> state.activeAuthorizationMode == AuthorizationMode.ROOT_DIRECT && state.rootReady
        ActionLevelFilter.SHELL -> when (state.activeAuthorizationMode) {
            AuthorizationMode.ROOT_DIRECT -> state.rootReady
            AuthorizationMode.SHELL_LEGACY -> state.shellReady
            AuthorizationMode.SHELL_TLS -> state.shellReady
            else -> false
        }
        else -> false
    }
}
