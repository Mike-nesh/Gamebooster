package com.thapp.gamebooster.ui.preview

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.thapp.gamebooster.ui.boost.*
import com.thapp.gamebooster.ui.games.*
import com.thapp.gamebooster.ui.profiles.*
import com.thapp.gamebooster.ui.tools.*
import com.thapp.gamebooster.ui.permissions.*
import com.thapp.gamebooster.ui.vip.*
import com.thapp.gamebooster.ui.diagnostics.*
import com.thapp.gamebooster.ui.theme.GameBoosterTheme
import com.thapp.gamebooster.R
import com.thapp.gamebooster.compat.model.*

@Preview(name = "Compacto 320", widthDp = 320, heightDp = 640)
@Preview(name = "Teléfono 360", widthDp = 360, heightDp = 780)
@Preview(name = "Teléfono 412", widthDp = 412, heightDp = 892)
@Preview(name = "Letra grande", widthDp = 360, heightDp = 780, fontScale = 1.5f)
@Preview(name = "Letra 200%", widthDp = 320, heightDp = 640, fontScale = 2f)
@Preview(name = "Horizontal", widthDp = 720, heightDp = 320)
@Preview(name = "Ventana mediana", widthDp = 600, heightDp = 960)
@Preview(name = "Tableta", widthDp = 1000, heightDp = 800)
@Preview(name = "RTL", widthDp = 360, heightDp = 780, locale = "ar")
@Preview(name = "Plegable", widthDp = 840, heightDp = 900)
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.ANNOTATION_CLASS)
@Retention(AnnotationRetention.BINARY)
annotation class ScreenSizes

@Composable
private fun PreviewTheme(content: @Composable () -> Unit) {
    GameBoosterTheme(darkTheme = true) { Surface(Modifier.fillMaxSize()) { content() } }
}

@ScreenSizes
@Composable
private fun HomePreview() = PreviewTheme {
    BoostScreen(BoostContract.State(gameLabel = "Mi juego favorito", packageName = "com.example.game", liveTempCelsius = 34.2f,
        liveRamFreeMb = 2840, supportedRefreshRates = listOf(60, 90, 120)), {})
}

@ScreenSizes
@Composable
private fun MonitoringPreview() = PreviewTheme {
    BoostScreen(BoostContract.State(), {}, options = BoostScreenOptions(monitoring = true))
}

@ScreenSizes
@Composable
private fun GamesPreview() = PreviewTheme {
    GamesScreen(GamesContract.State(isLoading = false, displayedGames = listOf(
        InstalledGame("com.example.one", "Un juego con un nombre bastante largo", 0, true, false, "Juego", 35),
        InstalledGame("com.example.two", "Mi juego", 0, false, true, "Manual", 35),
    )), {}, {}, {})
}

@ScreenSizes
@Composable
private fun ProfilesPreview() = PreviewTheme { ProfilesScreen(ProfilesContract.State(), {}, {}) }

@ScreenSizes
@Composable
private fun SettingsPreview() = PreviewTheme { WorkspaceSettingsScreen(ToolsUiState(), {}) }

@ScreenSizes
@Composable
private fun PermissionsPreview() = PreviewTheme {
    PermissionsScreen(PermissionsUiState(items = listOf(
        PermissionUiModel(PermissionId.OVERLAY, R.string.permission_overlay_title, R.string.permission_overlay_description, PermissionStatus.NOT_GRANTED, true),
        PermissionUiModel(PermissionId.USAGE_ACCESS, R.string.permission_usage_access_title, R.string.permission_usage_access_description, PermissionStatus.GRANTED, true),
    )), {})
}

@ScreenSizes
@Composable
private fun VipPreview() = PreviewTheme { VipScreen(VipContract.State(), {}) }

@ScreenSizes
@Composable
private fun DiagnosticsErrorPreview() = PreviewTheme { DiagnosticsScreen(DiagnosticsUiState.Error("No se pudo completar la lectura. Revisa los permisos y vuelve a intentarlo."), {}) }

@ScreenSizes
@Composable
private fun DiagnosticsPreview() = PreviewTheme {
    DiagnosticsScreen(
            uiState = DiagnosticsUiState.Success(
                deviceProfile = DeviceProfile(
                    manufacturer = "Google",
                    brand = "google",
                    model = "Pixel 8",
                    deviceCodeName = "shiba",
                    productName = "shiba",
                    androidRelease = "14",
                    sdkInt = 34,
                    supportedAbis = listOf("arm64-v8a"),
                    isLowRamDevice = false,
                    totalMemoryBytes = 8L * 1024 * 1024 * 1024,
                    kernelVersion = "5.15.110",
                    gpuRenderer = "Mali-G715",
                    socName = "Google Tensor G3",
                    romName = "Pixel UI",
                    dataSources = listOf(DeviceDataSource.PUBLIC_BUILD_API),
                ),
                authorizationState = AuthorizationState(
                    mode = AuthorizationMode.SHELL_TLS,
                    isRootAvailable = false,
                    isShellTlsAvailable = true,
                    shellUid = 2000,
                    details = "ADB Shell verificado.",
                ),
                oemCompatibility = OemCompatibility(
                    adapterId = "pixel",
                    displayName = "Google Pixel Adapter",
                    manufacturerMatched = true,
                    verificationState = OemVerificationState.VERIFIED_PRIVILEGED_PATH,
                    supportedFeatures = mapOf(
                        FeatureId.DEVICE_PROFILE to FeatureAvailability(
                            featureId = FeatureId.DEVICE_PROFILE,
                            support = FeatureSupport.SUPPORTED,
                            reason = "API pública.",
                            verificationMethod = "Consulta local.",
                            canBeRechecked = true,
                        ),
                    ),
                    notes = listOf("Datos de muestra para vista previa."),
                ),
            ),
        onRetry = {},
    )
}
