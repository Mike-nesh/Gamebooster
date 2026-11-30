package com.thapp.gamebooster.ui.boost

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thapp.gamebooster.R
import com.thapp.gamebooster.core.operation.OperationId
import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.presentation.catalog.catalogText
import com.thapp.gamebooster.ui.profiles.DEFAULT_PROFILE_PACKAGE_NAME
import com.thapp.gamebooster.ui.games.InstalledGame
import com.thapp.gamebooster.ui.games.GamesViewModel
import com.thapp.gamebooster.ui.adb.AdbWirelessHomeEntry
import com.thapp.gamebooster.ui.boost.catalog.ActionLevelFilter
import com.thapp.gamebooster.ui.boost.catalog.BoostActionCatalog
import com.thapp.gamebooster.ui.boost.components.FunctionRow
import com.thapp.gamebooster.ui.components.OperationReportCard
import com.thapp.gamebooster.ui.design.ActionButton
import com.thapp.gamebooster.ui.design.AdaptivePair
import com.thapp.gamebooster.ui.design.BoosterFeed
import com.thapp.gamebooster.ui.design.BoosterGlyph
import com.thapp.gamebooster.ui.design.BoosterPanel
import com.thapp.gamebooster.ui.design.ChoiceFlow
import com.thapp.gamebooster.ui.design.GlyphIcon
import com.thapp.gamebooster.ui.design.MetricTile
import com.thapp.gamebooster.ui.design.Notice
import com.thapp.gamebooster.ui.design.ScreenHeading
import com.thapp.gamebooster.ui.design.fullItem
import com.thapp.gamebooster.ui.theme.CyberSurface
import com.thapp.gamebooster.ui.theme.TextSecondary
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

private const val MAX_RECENT_OPERATION_REPORTS = 5

data class BoostNavigation(
    val onOpenGames: () -> Unit = {},
    val onOpenVpn: () -> Unit = {},
    val onOpenProfiles: () -> Unit = {},
    val onOpenPermissions: () -> Unit = {},
    val onOpenVip: () -> Unit = {},
    val onOpenDiagnostics: () -> Unit = {},
    val onOpenSettings: () -> Unit = {},
    val onOpenAdbWireless: () -> Unit = {},
    val onOpenMonitoring: () -> Unit = {},
)


/** Navigation and display-mode flags for the Boost screen. */
data class BoostScreenOptions(
    val navigation: BoostNavigation = BoostNavigation(),
    val monitoring: Boolean = false,
    val openCatalogByDefault: Boolean = false,
)

@Composable
@Suppress("FunctionNaming")
fun BoostRoute(
    navigation: BoostNavigation = BoostNavigation(),
    monitoring: Boolean = false,
    openCatalogByDefault: Boolean = false,
    viewModel: BoostViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val gamesViewModel: GamesViewModel = hiltViewModel()
    val gamesState by gamesViewModel.uiState.collectAsStateWithLifecycle()
    BoostScreen(
        state = state,
        games = gamesState.displayedGames,
        onIntent = viewModel::onIntent,
        options = BoostScreenOptions(navigation, monitoring, openCatalogByDefault),
    )
}

@Composable
// The large LazyGridScope keeps stable item keys and existing catalog callbacks intact.
@Suppress("FunctionNaming", "LongMethod", "CyclomaticComplexMethod")
fun BoostScreen(
    state: BoostContract.State,
    onIntent: (BoostContract.Intent) -> Unit,
    games: List<InstalledGame> = emptyList(),
    options: BoostScreenOptions = BoostScreenOptions(),
) {
    val navigation = options.navigation
    val monitoring = options.monitoring
    var filter by rememberSaveable { mutableStateOf(ActionLevelFilter.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    var restoreRequested by rememberSaveable { mutableStateOf(false) }
    var showTools by rememberSaveable { mutableStateOf(options.openCatalogByDefault) }
    var showSessionControls by rememberSaveable { mutableStateOf(false) }

    val handleIntent: (BoostContract.Intent) -> Unit = { intent ->
        if (intent is BoostContract.Intent.TurnOffAction) restoreRequested = true else onIntent(intent)
    }

    if (restoreRequested) {
        RestoreAllDialog({ restoreRequested = false }) {
            restoreRequested = false
            onIntent(BoostContract.Intent.RestoreSnapshotNow)
        }
    }

    val hasGame = state.packageName != DEFAULT_PROFILE_PACKAGE_NAME
    val canMeasure = state.vipUnlocked && when (state.activeAuthorizationMode) {
        AuthorizationMode.ROOT_DIRECT -> state.rootReady
        AuthorizationMode.SHELL_LEGACY -> state.shellReady
        AuthorizationMode.SHELL_TLS -> state.shellReady
        else -> false
    }

    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    // Stable key: only reload the catalog when the UI locale actually changes.
    val localeTag = configuration.locales.let { if (it.size() > 0) it[0].toLanguageTag() else "" }
    val localizedCatalog = remember(context, localeTag) {
        BoostActionCatalog.allActions(context::catalogText)
    }

    val activatedNumbers = remember(state.actionReportsByNumber) {
        state.actionReportsByNumber
            .filterValues { it.wasVerified && it.restoration?.success != true }
            .keys
    }
    val actions = remember(localizedCatalog, filter, query, activatedNumbers, monitoring) {
        BoostActionCatalog.filterActions(filter, query, localizedCatalog, activatedNumbers)
            .filter { it.isSupportedOnDevice }
            .filter { (it.number in monitoringOperations) == monitoring &&
                it.number != OperationId.GLOBAL_RESTORE.legacyNumber }
    }

    Column(Modifier.fillMaxSize()) {
        BoosterFeed(modifier = Modifier.weight(1f), singleColumn = true) {
            if (monitoring) fullItem("heading") {
                ScreenHeading(
                    stringResource(R.string.app_name),
                    stringResource(R.string.workspace_monitoring),
                    stringResource(R.string.workspace_monitoring_hint),
                )
            }
            if (monitoring) {
                fullItem("metrics") {
                    AdaptivePair(
                        {
                            MetricTile(
                                stringResource(R.string.screen_battery_temp_short),
                                state.liveTempCelsius?.let { stringResource(R.string.metric_degrees, it) }
                                    ?: stringResource(R.string.metric_missing_degrees),
                            )
                        },
                        {
                            MetricTile(
                                stringResource(R.string.screen_free_ram),
                                state.liveRamFreeMb?.let { stringResource(R.string.metric_mb, it) }
                                    ?: stringResource(R.string.metric_missing_mb),
                            )
                        },
                    )
                }
            }
            if (!monitoring) fullItem("neon_dashboard") {
                NeonHomeDashboard(
                    state = state,
                    games = games,
                    onIntent = onIntent,
                    actions = NeonDashboardActions(
                        games = navigation.onOpenGames,
                        vpn = navigation.onOpenVpn,
                        vip = navigation.onOpenVip,
                        adb = navigation.onOpenAdbWireless,
                        settings = navigation.onOpenSettings,
                        profiles = navigation.onOpenProfiles,
                        monitoring = navigation.onOpenMonitoring,
                        diagnostics = navigation.onOpenDiagnostics,
                        advanced = { showSessionControls = true; showTools = true },
                        sessions = { showSessionControls = !showSessionControls },
                    ),
                )
            }
            if (monitoring || showSessionControls) fullItem("session") {
                SessionControls(
                    state, onIntent, navigation.onOpenGames, navigation.onOpenProfiles,
                    navigation.onOpenPermissions, navigation.onOpenVip,
                    navigation.onOpenAdbWireless,
                )
            }
            if (monitoring) {
                fullItem("monitor_settings") {
                    ActionButton(
                        stringResource(R.string.workspace_preferences),
                        navigation.onOpenSettings,
                        secondary = true,
                    )
                }
                boostMeasurementPanels(state, handleIntent, hasGame, canMeasure, navigation.onOpenDiagnostics)
            } else {
                fullItem("tool_toggle") {
                    BoosterPanel {
                        Text(stringResource(R.string.gb2_tools_explanation), color = TextSecondary)
                        ActionButton(
                            label = stringResource(if (showTools) R.string.gb2_hide_tools else R.string.gb2_show_tools),
                            onClick = { showTools = !showTools },
                            secondary = true,
                        )
                    }
                }
                if (showTools) fullItem("filters") {
                    BoosterPanel {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            label = { Text(stringResource(R.string.ui_search_tool)) },
                            singleLine = true,
                            leadingIcon = { GlyphIcon(BoosterGlyph.SEARCH) },
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        ChoiceFlow {
                            ActionLevelFilter.entries.forEach { level ->
                                FilterChip(
                                    selected = filter == level,
                                    onClick = { filter = level },
                                    label = { Text(stringResource(level.labelRes)) },
                                    modifier = Modifier.heightIn(min = 44.dp),
                                )
                            }
                        }
                    }
                }
            }
            if ((monitoring || showTools) && actions.isEmpty()) {
                fullItem("no_tools") {
                    Notice(stringResource(R.string.ui_action_no_tools_match_that_name_try_another_searc_2a9e30))
                }
            }
            if (monitoring || showTools) items(actions, key = { "action_${it.number}" }) { item ->
                FunctionRow(
                    item = item,
                    report = state.actionReportsByNumber[item.number],
                    isWorking = state.isWorking,
                    working = state.workingActionNumber == item.number,
                    vipUnlocked = state.vipUnlocked,
                    onExecute = { value, confirmed ->
                        onIntent(BoostContract.Intent.ExecuteCatalogAction(item.number, value, confirmed))
                    },
                    activeMode = state.activeAuthorizationMode,
                    rootReady = state.rootReady,
                    shellReady = state.shellReady,
                    supportedRefreshRates = state.supportedRefreshRates,
                    onEvaluateAb = { onIntent(BoostContract.Intent.EvaluateAbForAction(item.number)) },
                    onTurnOff = { handleIntent(BoostContract.Intent.TurnOffAction(item.number)) },
                    onLockedClick = navigation.onOpenVip,
                    onResolveRequirement = {
                        if (!hasGame && item.requiresGame) navigation.onOpenGames() else navigation.onOpenPermissions()
                    },
                    enabled = hasGame || !item.requiresGame,
                )
            }
            if (monitoring) items(state.reports.take(MAX_RECENT_OPERATION_REPORTS), key =
                { "${it.operationId}_${it.action}" }) {
                OperationReportCard(it) }
        }

        val hasUnrestoredReport = state.actionReportsByNumber.values.any {
            it.wasVerified && it.reversible && it.restoration?.success != true
        }
        if (state.hasActiveSnapshot || hasUnrestoredReport) {
            Surface(modifier = Modifier.fillMaxWidth(), color = CyberSurface, shadowElevation = 12.dp) {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    ActionButton(
                        label = stringResource(R.string.phase3_restore_all_button),
                        onClick = { restoreRequested = true },
                        enabled = !state.isWorking,
                        secondary = true,
                    )
                }
            }
        }
    }
}

internal val monitoringOperations = setOf(
    OperationId.LECTURA_COMPLETA_DE_SENSORES_TERMICOS.legacyNumber,
    OperationId.METRICAS_EXACTAS_DE_FRAMETIME_JANK_P95_P99.legacyNumber,
    OperationId.LECTURA_REAL_DE_PRIORIDADES_NICE_OOM_SCORE_ADJ.legacyNumber,
    OperationId.OVERLAY_METRICS.legacyNumber,
    OperationId.OVERLAY_CONFIGURATION.legacyNumber,
    OperationId.CONNECTION_DIAGNOSTIC.legacyNumber,
    OperationId.PERMISSION_DIAGNOSTIC.legacyNumber,
    OperationId.GAME_DIAGNOSTIC.legacyNumber,
    OperationId.THERMAL_DIAGNOSTIC.legacyNumber,
)
