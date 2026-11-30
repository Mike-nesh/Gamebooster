package com.thapp.gamebooster.ui.vpn

import com.thapp.gamebooster.BuildConfig
import com.thapp.gamebooster.ads.vip.VipState
import com.thapp.gamebooster.core.mvi.UiEffect
import com.thapp.gamebooster.core.mvi.UiIntent
import com.thapp.gamebooster.core.mvi.UiState
import com.thapp.gamebooster.core.net.AppNetPolicy
import com.thapp.gamebooster.core.net.ThrottlePreset

enum class VpnAppTab { USER, SYSTEM }

/**
 * Rule selection and execution are intentionally different: ALLOW,
 * BYPASS and THROTTLE can be saved. BLOCK runs in production;
 * an explicit debug-only hybrid trial is opt-in and time-limited.
 */
data class VpnAppItem(
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val blockEligible: Boolean = false,
    val policy: AppNetPolicy = AppNetPolicy.ALLOW,
    val preset: ThrottlePreset = ThrottlePreset.KB64,
    val customBytesPerSecond: Int? = null,
) {
    val isBlocked: Boolean get() = policy == AppNetPolicy.BLOCK
    val isThrottleConfigured: Boolean get() = policy == AppNetPolicy.THROTTLE
}

object VpnContract {
    data class State(
        val isLoading: Boolean = true,
        val savingRules: Boolean = false,
        val savingDns: Boolean = false,
        val vpnActive: Boolean = false,
        val liveBlockedCount: Int = 0,
        val debugTestActive: Boolean = false,
        val hybridExperimentActive: Boolean = false,
        val hybridDebugSelectedPackage: String? = null,
        val hybridDebugAcknowledged: Boolean = false,
        val hybridDebugNativeRequested: Boolean = false,
        val hybridDebugNativeMixedRequested: Boolean = false,
        val debugSelectedPackage: String? = null,
        val debugAcknowledged: Boolean = false,
        val forwardingAvailable: Boolean = false,
        val bandwidthShapingAvailable: Boolean = false,
        val hybridCertified: Boolean =
            BuildConfig.VPN_HYBRID_PROTOCOL_VALIDATED &&
                BuildConfig.VPN_HYBRID_DEVICE_VALIDATED,
        val vipGraceActive: Boolean = false,
        val isGameSessionActive: Boolean = false,
        val vip: VipState = VipState.Initial,
        val selectedTab: VpnAppTab = VpnAppTab.USER,
        val searchQuery: String = "",
        val allApps: List<VpnAppItem> = emptyList(),
        val blockedPackages: Set<String> = emptySet(),
        val customRateDrafts: Map<String, String> = emptyMap(),
        val dnsEnabled: Boolean = false,
        val dnsDomainsDraft: String = "",
        val dnsSavedCount: Int = 0,
        val dnsDirty: Boolean = false,
        val statusMessage: String? = null,
        val dnsStatusMessage: String? = null,
        val activeTcpConnections: Int = 0,
        val activeUdpFlows: Int = 0,
        val dnsCacheHits: Long = 0L,
        val dnsBlockedDomains: Long = 0L,
        val shapedUploadBytes: Long = 0L,
        val shapedDownloadBytes: Long = 0L,
        val limitedUidCount: Int = 0,
        val refusedConnections: Long = 0L,
        val droppedPackets: Long = 0L,
    ) : UiState {
        val displayedApps: List<VpnAppItem>
            get() {
                val query = searchQuery.trim().lowercase()
                return allApps.filter { app ->
                    val tabMatches = (selectedTab == VpnAppTab.SYSTEM) == app.isSystem
                    val queryMatches = query.isEmpty() ||
                        app.label.lowercase().contains(query) ||
                        app.packageName.lowercase().contains(query)
                    tabMatches && queryMatches
                }
            }

        val isVipStartAllowed: Boolean get() = vip.isUnlocked
        val requestedThrottleCount: Int
            get() = allApps.count { it.policy == AppNetPolicy.THROTTLE }
    }

    sealed interface Intent : UiIntent {
        data object RefreshApps : Intent
        data class SelectTab(val tab: VpnAppTab) : Intent
        data class UpdateSearch(val query: String) : Intent

        // Older toggle and bulk commands remain for existing navigation.
        data class ToggleAppBlock(val packageName: String, val blocked: Boolean) : Intent
        data class SetAppPolicy(val packageName: String, val policy: AppNetPolicy) : Intent
        data class SetThrottlePreset(val packageName: String, val preset: ThrottlePreset) : Intent
        data class UpdateCustomRateDraft(val packageName: String, val draft: String) : Intent
        data class SaveCustomRate(val packageName: String) : Intent

        data class ToggleMasterVpn(val enable: Boolean) : Intent
        data object StartHybridVpn : Intent
        data class SelectHybridDebugApp(val packageName: String) : Intent
        data class AcknowledgeHybridDebug(val checked: Boolean) : Intent
        data class SetHybridDebugNative(val checked: Boolean) : Intent
        data class SetHybridDebugNativeMixed(val checked: Boolean) : Intent
        data object StartHybridDebug : Intent
        data object OnVpnPermissionGranted : Intent
        data object OnVpnPermissionDenied : Intent
        data class SelectDebugApp(val packageName: String) : Intent
        data class SetDebugAcknowledged(val checked: Boolean) : Intent
        data object StartDebugVpn : Intent
        data object StopDebugVpn : Intent
        data object BlockAllDisplayed : Intent
        data object AllowAllDisplayed : Intent
        data object ClearAllBlocks : Intent

        data class SetDnsEnabled(val enabled: Boolean) : Intent
        data class UpdateDnsDomainsDraft(val draft: String) : Intent
        data object SaveDnsSettings : Intent
        data object RefreshVip : Intent
    }

    sealed interface Effect : UiEffect {
        data object RequestVpnPermission : Effect
    }
}
