package com.thapp.gamebooster.ui.navigation

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.thapp.gamebooster.ui.adb.AdbWirelessRoute
import com.thapp.gamebooster.ui.boost.BoostRoute
import com.thapp.gamebooster.ui.boost.BoostNavigation
import com.thapp.gamebooster.ui.boost.BoostViewModel
import com.thapp.gamebooster.ui.diagnostics.DiagnosticsRoute
import com.thapp.gamebooster.ui.games.GamesRoute
import com.thapp.gamebooster.ui.more.MoreRoute
import com.thapp.gamebooster.ui.more.MoreHubActions
import com.thapp.gamebooster.ui.permissions.PermissionId
import com.thapp.gamebooster.ui.permissions.PermissionsRoute
import com.thapp.gamebooster.ui.profiles.ProfilesRoute
import com.thapp.gamebooster.ui.vip.VipRoute
import com.thapp.gamebooster.ui.vpn.VpnRoute
import androidx.core.net.toUri

@Composable
@Suppress("FunctionNaming")
fun AppNavGraph(
    navController: NavHostController,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // Activity-scoped on purpose: HOME and MONITORING share the same session.
    val workspace: BoostViewModel = hiltViewModel()

    NavHost(
        navController = navController,
        startDestination = Routes.HOME,
        modifier = modifier,
    ) {
        listOf(Routes.HOME, Routes.MONITORING, Routes.CATALOG).forEach { destination ->
            composable(destination) {
                BoostRoute(
                    navigation = BoostNavigation(
                        onOpenGames = { navController.navigate(Routes.GAMES) },
                        onOpenVpn = { navController.navigate(Routes.VPN) },
                        onOpenProfiles = { navController.navigate(Routes.PROFILES) },
                        onOpenPermissions = { navController.navigate(Routes.PERMISSIONS) },
                        onOpenVip = { navController.navigate(Routes.VIP) },
                        onOpenDiagnostics = { navController.navigate(Routes.DIAGNOSTICS) },
                        onOpenSettings = { navController.navigate(Routes.PREFERENCES) },
                        onOpenAdbWireless = { navController.navigate(Routes.ADB_WIRELESS) },
                        onOpenMonitoring = { navController.navigate(Routes.MONITORING) },
                    ),
                    monitoring = destination == Routes.MONITORING,
                    openCatalogByDefault = destination == Routes.CATALOG,
                    viewModel = workspace,
                )
            }
        }

        composable(Routes.MORE) {
            MoreRoute(
                actions = MoreHubActions(
                    onVip = { navController.navigate(Routes.VIP) },
                    onPermissions = { navController.navigate(Routes.PERMISSIONS) },
                    onProfiles = { navController.navigate(Routes.PROFILES) },
                    onPreferences = { navController.navigate(Routes.PREFERENCES) },
                    onDiagnostics = { navController.navigate(Routes.DIAGNOSTICS) },
                    onAdbWireless = { navController.navigate(Routes.ADB_WIRELESS) },
                    onVpn = { navController.navigate(Routes.VPN) },
                    onGames = { navController.navigate(Routes.GAMES) },
                    onMonitoring = { navController.navigate(Routes.MONITORING) },
                    onAdvancedCatalog = { navController.navigate(Routes.CATALOG) },
                ),
            )
        }

        composable(Routes.VPN) {
            VpnRoute()
        }

        composable(Routes.ADB_WIRELESS) {
            AdbWirelessRoute()
        }

        composable(Routes.VIP) {
            VipRoute()
        }

        composable(Routes.PREFERENCES) {
            com.thapp.gamebooster.ui.tools.WorkspaceSettingsRoute()
        }

        composable(Routes.GAMES) {
            GamesRoute(
                onOpenBoostForPackage = { _ ->
                    navController.popBackStack(Routes.HOME, inclusive = false)
                },
                onOpenProfiles = { navController.navigate(Routes.PROFILES) },
            )
        }

        composable(Routes.PROFILES) {
            ProfilesRoute(
                onNavigateToBoost = { navController.popBackStack(Routes.HOME, inclusive = false) },
            )
        }

        composable(Routes.PERMISSIONS) {
            PermissionsRoute(
                onOpenAdbWireless = { navController.navigate(Routes.ADB_WIRELESS) },
                onOpenSystemSettings = { permissionId ->
                    openSystemSettings(context, permissionId)
                },
            )
        }

        composable(Routes.DIAGNOSTICS) {
            DiagnosticsRoute()
        }
    }
}

/**
 * Opens the Android settings page that grants [permissionId].
 *
 * Some OEMs (Samsung, Xiaomi, OPPO, realme...) ship custom activities that do
 * not resolve every ACTION_* constant. If the primary intent fails we fall
 * back to the generic Settings app so the user is never stuck.
 */
private fun openSystemSettings(context: Context, permissionId: PermissionId) {
    val intent = when (permissionId) {
        PermissionId.OVERLAY ->
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:${context.packageName}".toUri())
        PermissionId.USAGE_ACCESS ->
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
        PermissionId.DO_NOT_DISTURB ->
            Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
        PermissionId.ACCESSIBILITY ->
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
    }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    if (runCatching { context.startActivity(intent) }.isSuccess) return

    val fallback = Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(fallback) }
}
