package com.thapp.gamebooster.ui.permissions

import androidx.compose.ui.res.stringResource
import com.thapp.gamebooster.R

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.ui.platform.LocalContext
import com.thapp.gamebooster.assist.GameAssistAccessibilityService
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.thapp.gamebooster.ui.design.ActionButton
import com.thapp.gamebooster.ui.design.BoosterFeed
import com.thapp.gamebooster.ui.design.BoosterPanel
import com.thapp.gamebooster.ui.design.ChoiceFlow
import com.thapp.gamebooster.ui.design.Notice
import com.thapp.gamebooster.ui.design.ScreenHeading
import com.thapp.gamebooster.ui.design.SectionHeading
import com.thapp.gamebooster.ui.design.StatusPill
import com.thapp.gamebooster.ui.design.fullItem
import com.thapp.gamebooster.ui.theme.BoosterAmber
import com.thapp.gamebooster.ui.theme.BoosterCyan
import com.thapp.gamebooster.ui.theme.BoosterGreen
import com.thapp.gamebooster.ui.theme.TextSecondary
import androidx.core.content.edit
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.thapp.gamebooster.privileged.root.RootEngineCapability
import com.thapp.gamebooster.privileged.root.RootVerificationStatus

@Composable
@Suppress("FunctionNaming")
fun PermissionsRoute(
    onOpenSystemSettings: (PermissionId) -> Unit,
    onOpenAdbWireless: () -> Unit = {},
    viewModel: PermissionsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onIntent(PermissionsIntent.Refresh)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.uiEffect.collect { effect ->
            when (effect) {
                is PermissionsEffect.LaunchSystemSettings -> {
                    onOpenSystemSettings(effect.permissionId)
                }
            }
        }
    }

    PermissionsScreen(
        uiState = uiState,
        onOpenSystemSettings = { permissionId ->
            viewModel.onIntent(PermissionsIntent.OpenSystemSettings(permissionId))
        },
        onOpenAdbWireless = onOpenAdbWireless,
    )
}

@Composable
@Suppress("FunctionNaming")
fun PermissionsScreen(
    uiState: PermissionsUiState,
    onOpenSystemSettings: (PermissionId) -> Unit,
    onOpenAdbWireless: () -> Unit = {},
) {
    val granted = uiState.items.count { it.status == PermissionStatus.GRANTED }
    BoosterFeed {
        fullItem("heading") { ScreenHeading(stringResource(R.string.ui_action_you_are_in_control_3021ec),
            stringResource(R.string.ui_action_permissions_73214b), stringResource(R.string
            .ui_action_enable_the_access_required_by_the_features_8e7602)) }
        fullItem("progress") {
            BoosterPanel {
                ChoiceFlow { StatusPill(stringResource(R.string.ui_action_permissions_granted_1_s_of_2_s_fdda5a,
                    granted, uiState.items.size), BoosterGreen) }
                LinearProgressIndicator(progress = { granted.toFloat() / uiState.items.size.coerceAtLeast(1) },
                    modifier = Modifier.fillMaxWidth(), color = BoosterGreen)
                Text(stringResource(R.string.ui_permissions_revocable), color = TextSecondary)
            }
        }
        items(uiState.items, key = { it.id }) { PermissionItem(it, onOpenSystemSettings) }
        fullItem("assist") { AssistiveControlsCard(onOpenSystemSettings) }
        fullItem("adb_connection") {
            BoosterPanel(accent = BoosterCyan) {
                SectionHeading("Conexión ADB inalámbrica", "Empareja, conecta y verifica sin salir de Gamebooster")
                ActionButton("ABRIR CONEXIÓN ADB", onOpenAdbWireless)
            }
        }
        fullItem("root_connection") { RootAuthorizationCard() }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun RootAuthorizationCard(
    viewModel: RootAuthorizationViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val isConnecting = state.status == RootVerificationStatus.CONNECTING
    val verified = state.status == RootVerificationStatus.VERIFIED
    val (statusLabel, statusColor) = when (state.status) {
        RootVerificationStatus.DISCONNECTED ->
            R.string.root_engine_disconnected to BoosterAmber
        RootVerificationStatus.CONNECTING ->
            R.string.root_engine_connecting to BoosterCyan
        RootVerificationStatus.VERIFIED ->
            R.string.root_engine_verified to BoosterGreen
        RootVerificationStatus.PROVIDER_NOT_FOUND ->
            R.string.root_engine_provider_missing to BoosterAmber
        RootVerificationStatus.AUTHORIZATION_REQUIRED ->
            R.string.root_engine_authorization_required to BoosterAmber
        RootVerificationStatus.WRONG_UID ->
            R.string.root_engine_wrong_uid to BoosterAmber
        RootVerificationStatus.ROOT_SERVICE_UNAVAILABLE ->
            R.string.root_engine_service_unavailable to BoosterAmber
        RootVerificationStatus.ERROR ->
            R.string.root_engine_error to BoosterAmber
    }

    BoosterPanel(accent = if (verified) BoosterGreen else BoosterCyan) {
        SectionHeading(
            stringResource(R.string.root_engine_title),
            stringResource(R.string.root_engine_description),
        )
        StatusPill(stringResource(statusLabel), statusColor)
        if (isConnecting) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        if (state.uid != null) {
            Text("${stringResource(R.string.root_engine_uid)}: ${state.uid}", color = TextSecondary)
        }
        if (state.uid == 0) {
            val provider = when (state.implementation) {
                com.thapp.gamebooster.privileged.root.RootImplementation.MAGISK -> "Magisk"
                com.thapp.gamebooster.privileged.root.RootImplementation.KERNEL_SU -> "KernelSU"
                com.thapp.gamebooster.privileged.root.RootImplementation.APATCH -> "APatch"
                com.thapp.gamebooster.privileged.root.RootImplementation.UNKNOWN ->
                    stringResource(R.string.root_engine_provider_unknown)
            }
            Text("${stringResource(R.string.root_engine_provider)}: $provider", color = TextSecondary)
            state.selinuxMode?.let {
                Text("${stringResource(R.string.root_engine_selinux)}: $it", color = TextSecondary)
            }
            Text(stringResource(R.string.root_engine_capabilities), color = TextSecondary)
            state.capabilities.forEach { capability ->
                val label = when (capability) {
                    RootEngineCapability.UID_0_VERIFIED -> R.string.root_engine_capability_uid
                    RootEngineCapability.LIBSU_SHELL -> R.string.root_engine_capability_shell
                    RootEngineCapability.ROOT_SERVICE_BINDER -> R.string.root_engine_capability_service
                    RootEngineCapability.SELINUX_INSPECTION -> R.string.root_engine_capability_selinux
                }
                Text("• ${stringResource(label)}", color = TextSecondary)
            }
        }
        Text(error ?: state.message, color = TextSecondary)
        ActionButton(
            stringResource(if (verified) R.string.root_engine_verify else R.string.root_engine_request),
            viewModel::verify,
            enabled = !isConnecting,
        )
        if (state.status != RootVerificationStatus.DISCONNECTED &&
            state.status != RootVerificationStatus.PROVIDER_NOT_FOUND
        ) {
            ActionButton(
                stringResource(R.string.root_engine_release),
                viewModel::release,
                enabled = !isConnecting,
                secondary = true,
            )
        }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun AssistiveControlsCard(onOpenSystemSettings: (PermissionId) -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) {
        context.getSharedPreferences(GameAssistAccessibilityService.PREFS, Context.MODE_PRIVATE)
    }
    var consent by remember { mutableStateOf(prefs.getBoolean(GameAssistAccessibilityService.KEY_CONSENT, false)) }
    var overlay by remember { mutableStateOf(prefs.getBoolean(GameAssistAccessibilityService.KEY_OVERLAY, false)) }
    var disclosure by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    @android.annotation.SuppressLint("UseKtx")
    fun serviceEnabled(): Boolean {
        val manager = context.getSystemService(AccessibilityManager::class.java)
        return manager?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            ?.any {
                it.resolveInfo.serviceInfo.packageName == context.packageName &&
                    it.resolveInfo.serviceInfo.name == GameAssistAccessibilityService::class.java.name
            } == true
    }
    var enabled by remember { mutableStateOf(serviceEnabled()) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) enabled = serviceEnabled()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BoosterPanel {
        SectionHeading(stringResource(R.string.gb2_assist_title), stringResource(R.string.gb2_assist_description))
        StatusPill(stringResource(if (enabled) R.string.gb2_access_enabled else R.string.gb2_access_disabled),
            if (enabled) BoosterGreen else BoosterAmber)
        Text(stringResource(R.string.gb2_access_limitations), color = TextSecondary)
        if (!consent) {
            ActionButton(stringResource(R.string.gb2_access_review), { disclosure = true })
        } else {
            ActionButton(stringResource(R.string.gb2_access_open_settings), {
                onOpenSystemSettings(PermissionId.ACCESSIBILITY)
            }, secondary = true)
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(stringResource(R.string.gb2_assist_show_controls), modifier = Modifier.weight(1f))
                Switch(
                    checked = overlay,
                    onCheckedChange = { checked ->
                        overlay = checked
                        prefs.edit { putBoolean(GameAssistAccessibilityService.KEY_OVERLAY, checked) }
                    },
                    enabled = enabled,
                )
            }
            TextButton(onClick = {
                consent = false
                overlay = false
                prefs.edit {
                    putBoolean(GameAssistAccessibilityService.KEY_OVERLAY, false)
                    putBoolean(GameAssistAccessibilityService.KEY_CONSENT, false)
                }
            }) { Text(stringResource(R.string.gb2_access_revoke_consent)) }
        }
    }
    if (disclosure) AlertDialog(
        onDismissRequest = { disclosure = false },
        title = { Text(stringResource(R.string.gb2_access_disclosure_title)) },
        text = { Text(stringResource(R.string.gb2_access_disclosure)) },
        confirmButton = {
            TextButton(onClick = {
                prefs.edit { putBoolean(GameAssistAccessibilityService.KEY_CONSENT, true) }
                consent = true
                disclosure = false
                onOpenSystemSettings(PermissionId.ACCESSIBILITY)
            }) { Text(stringResource(R.string.gb2_access_accept)) }
        },
        dismissButton = {
            TextButton(onClick = { disclosure = false }) { Text(stringResource(R.string.screen_cancel)) }
        },
    )
}
