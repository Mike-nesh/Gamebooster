package com.thapp.gamebooster

import androidx.compose.ui.res.stringResource

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.thapp.gamebooster.ads.AdsManager
import com.thapp.gamebooster.ads.RewardedAdController
import com.thapp.gamebooster.ui.design.BoosterGlyph
import com.thapp.gamebooster.ui.design.GlyphIcon
import com.thapp.gamebooster.ui.navigation.AppNavGraph
import com.thapp.gamebooster.ui.navigation.BottomNavItem
import com.thapp.gamebooster.ui.navigation.Routes
import com.thapp.gamebooster.ui.theme.BoosterCyan
import com.thapp.gamebooster.ui.theme.BoosterNavActive
import com.thapp.gamebooster.ui.theme.BoosterNavSelectedBg
import com.thapp.gamebooster.ui.theme.CyberBlack
import com.thapp.gamebooster.ui.theme.CyberCardElevated
import com.thapp.gamebooster.ui.theme.CyberSurface
import com.thapp.gamebooster.ui.theme.GameBoosterTheme
import com.thapp.gamebooster.ui.theme.TextSecondary
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.getValue

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var adsManager: AdsManager

    @Inject
    lateinit var rewardedAdController: RewardedAdController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )

        rewardedAdController.attachActivity(this)
        lifecycleScope.launch {
            runCatching {
                adsManager.initialize(this@MainActivity)
            }
        }

        setContent {
            GameBoosterTheme(darkTheme = true) {
                val navController = rememberNavController()
                BoosterAppShell(navController)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        rewardedAdController.attachActivity(this)
    }

    override fun onDestroy() {
        rewardedAdController.detachActivity(this)
        super.onDestroy()
    }
}


@Composable
@Suppress("FunctionNaming")
private fun BoosterAppShell(navController: NavHostController) {
    val entry by navController.currentBackStackEntryAsState()
    val route = entry?.destination?.route ?: Routes.HOME
    val secondary = route !in BottomNavItem.entries.map { it.route }
    val selectedRoute = when (route) {
        Routes.GAMES -> Routes.GAMES
        Routes.VIP -> Routes.VIP
        Routes.PROFILES -> Routes.PROFILES
        Routes.MORE, Routes.PERMISSIONS, Routes.PREFERENCES, Routes.DIAGNOSTICS,
            Routes.VPN, Routes.ADB_WIRELESS, Routes.MONITORING, Routes.CATALOG -> Routes.MORE
        else -> Routes.HOME
    }
    val navigate: (String) -> Unit = { target ->
        if (target != route) {
            if (target == Routes.HOME) {
                // HOME is always the root destination. Pop back to the
                // existing instance rather than restoring a saved VPN or
                // secondary back stack in response to the Jugar tab.
                if (!navController.popBackStack(Routes.HOME, inclusive = false)) {
                    navController.navigate(Routes.HOME) { launchSingleTop = true }
                }
            } else {
                navController.navigate(target) {
                    popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                    launchSingleTop = true
                    restoreState = true
                }
            }
        }
    }
    Surface(Modifier.fillMaxSize(), color = CyberBlack) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
            val rail = this.maxWidth >= 600.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            Row(Modifier.fillMaxSize()) {
                if (rail) {
                    Surface(color = CyberSurface) {
                        Column(
                            Modifier.width(if (LocalDensity.current.fontScale > 1.4f) 124.dp else 96.dp)
                                .fillMaxHeight().verticalScroll(rememberScrollState()).padding(8.dp).selectableGroup(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            GlyphIcon(BoosterGlyph.BOOST, Modifier.padding(vertical = 20.dp).size(32.dp))
                            BottomNavItem.entries.forEach { item ->
                                NavDestination(item, item.route == selectedRoute, { navigate(item.route) },
                                    Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    if (secondary) {
                        Surface(color = CyberBlack) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TextButton(onClick = {
                                    if (!navController.popBackStack()) {
                                        navigate(Routes.HOME)
                                    }
                                }) {
                                    GlyphIcon(BoosterGlyph.BACK, tint = BoosterCyan)
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.ui_action_back_84a715))
                                }
                            }
                        }
                    }
                    AppNavGraph(navController, Modifier.weight(1f).fillMaxWidth())
                    if (!rail) {
                        Surface(color = CyberSurface, shadowElevation = 8.dp) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)
                                .selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                BottomNavItem.entries.forEach { item ->
                                    NavDestination(item, item.route == selectedRoute, { navigate(item.route) },
                                        Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun NavDestination(item: BottomNavItem, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val color = if (selected) BoosterNavActive else TextSecondary
    Column(
        modifier.clip(RoundedCornerShape(16.dp))
            .background(if (selected) BoosterNavSelectedBg else CyberSurface)
            .selectable(selected, role = Role.Tab, onClick = onClick)
            .heightIn(min = 62.dp).padding(horizontal = 2.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        GlyphIcon(item.glyph, tint = color)
        Text(androidx.compose.ui.res.stringResource(item.labelRes), color = color,
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center, maxLines = 2)
    }
}
