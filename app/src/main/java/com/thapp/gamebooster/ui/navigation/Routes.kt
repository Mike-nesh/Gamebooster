package com.thapp.gamebooster.ui.navigation

import androidx.annotation.StringRes
import com.thapp.gamebooster.R
import com.thapp.gamebooster.ui.design.BoosterGlyph

object Routes {
    const val HOME = "home"
    const val PREFERENCES = "preferences"
    const val MONITORING = "monitoring"
    const val CATALOG = "catalog"
    const val GAMES = "games"
    const val PROFILES = "profiles"
    const val DIAGNOSTICS = "diagnostics"
    const val PERMISSIONS = "permissions"
    const val VIP = "vip"
    const val MORE = "more"
    const val VPN = "vpn"
    const val ADB_WIRELESS = "adb_wireless"
}

/** Five real destinations corresponding to the selected neon dashboard design. */
enum class BottomNavItem(val route: String, @param:StringRes val labelRes: Int, val glyph: BoosterGlyph) {
    HOME(Routes.HOME, R.string.neon_nav_home, BoosterGlyph.HOME),
    GAMES(Routes.GAMES, R.string.neon_nav_games, BoosterGlyph.GAME),
    TOOLS(Routes.MORE, R.string.neon_nav_tools, BoosterGlyph.GRID),
    REWARDS(Routes.VIP, R.string.neon_nav_rewards, BoosterGlyph.GIFT),
    PROFILE(Routes.PROFILES, R.string.neon_nav_profile, BoosterGlyph.USER),
}
