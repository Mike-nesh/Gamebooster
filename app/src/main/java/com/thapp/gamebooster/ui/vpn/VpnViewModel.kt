package com.thapp.gamebooster.ui.vpn

import android.content.Context
import android.net.VpnService
import androidx.lifecycle.viewModelScope
import com.thapp.gamebooster.R
import com.thapp.gamebooster.BuildConfig
import com.thapp.gamebooster.ads.vip.VipManager
import com.thapp.gamebooster.core.dispatchers.DispatcherProvider
import com.thapp.gamebooster.core.mvi.MviViewModel
import com.thapp.gamebooster.core.net.AppNetPolicy
import com.thapp.gamebooster.core.net.AppNetRule
import com.thapp.gamebooster.core.net.ThrottlePreset
import com.thapp.gamebooster.engines.vpn.NetBlockerVpnService
import com.thapp.gamebooster.engines.vpn.relay.HybridDebugAuthorization
import com.thapp.gamebooster.engines.vpn.dns.DnsPrivacyPolicyRepository
import com.thapp.gamebooster.engines.vpn.policy.AppNetPolicyRepository
import com.thapp.gamebooster.session.GameSessionManager
import com.thapp.gamebooster.session.SessionState
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * User intent can be stored for BYPASS/ALLOW/THROTTLE/BLOCK.
 * BLOCK is the production default. Hybrid requires both validation flags;
 * debug builds also expose an explicit, time-limited diagnostic experiment.
 */
@HiltViewModel
class VpnViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val policies: AppNetPolicyRepository,
    private val dns: DnsPrivacyPolicyRepository,
    private val vip: VipManager,
    private val sessions: GameSessionManager,
    private val dispatchers: DispatcherProvider,
) : MviViewModel<VpnContract.State, VpnContract.Intent, VpnContract.Effect>(
    VpnContract.State(),
) {
    private val policyMutation = Mutex()
    private val dnsMutation = Mutex()
    private enum class ConsentRequest { NONE, BLOCK, DEBUG_BLOCK, HYBRID, DEBUG_HYBRID }
    private var pendingConsent = ConsentRequest.NONE

    init {
        observeBackend()
        observePolicies()
        observeDns()
        observeVipAndSession()
        startVipTicker()
        loadApps()
    }

    private fun observeBackend() {
        viewModelScope.launch {
            NetBlockerVpnService.status.collectLatest { value ->
                setState {
                    copy(
                        vpnActive = value.running,
                        liveBlockedCount = value.blockedCount,
                        debugTestActive = value.debugTestActive,
                        hybridExperimentActive = value.hybridExperimentActive,
                        vipGraceActive = value.vipGraceActive,
                        forwardingAvailable = value.forwardingSupported,
                        bandwidthShapingAvailable = value.bandwidthThrottlingSupported,
                        statusMessage = when {
                            value.error != null -> value.error
                            value.vipGraceActive ->
                                "Pase VIP vencido: la VPN de bloqueo seguirá hasta que termine la partida."
                            value.debugTestActive ->
                                "PRUEBA BLOCK: una aplicación aislada; se detendrá en 5 minutos."
                            value.hybridExperimentActive ->
                                "EXPERIMENTAL, no certificada: una app, máximo 3 minutos. Puedes detenerla cuando quieras."
                            value.running && value.forwardingSupported ->
                                if (value.bandwidthThrottlingSupported)
                                    "Canal híbrido iniciado: BLOCK, ALLOW y THROTTLE habilitados. " +
                                        "La mejora de velocidad depende del tráfico y del teléfono."
                                else "Túnel ALLOW activo; limitación THROTTLE aún no disponible."
                            value.running ->
                                "Protección BLOCK activa. ALLOW y THROTTLE aún no retransmiten tráfico."
                            else -> statusMessage?.takeUnless {
                                it.startsWith("Pase VIP vencido:")
                            }
                        },
                        activeTcpConnections = value.activeTcpConnections,
                        activeUdpFlows = value.activeUdpFlows,
                        dnsCacheHits = value.dnsCacheHits,
                        dnsBlockedDomains = value.dnsBlockedDomains,
                        shapedUploadBytes = value.shapedUploadBytes,
                        shapedDownloadBytes = value.shapedDownloadBytes,
                        limitedUidCount = value.limitedUidCount,
                        refusedConnections = value.refusedConnections,
                        droppedPackets = value.droppedPackets,
                    )
                }
            }
        }
    }

    private fun observePolicies() {
        viewModelScope.launch(dispatchers.io) {
            try {
                policies.rules.collectLatest { snapshot ->
                    val blocked = snapshot.values.asSequence()
                        .filter { it.policy == AppNetPolicy.BLOCK }
                        .mapTo(linkedSetOf()) { it.packageName }
                    setState {
                        copy(
                            blockedPackages = blocked,
                            allApps = allApps.map { app ->
                                val rule = snapshot[app.packageName]
                                app.copy(
                                    policy = rule?.policy ?: AppNetPolicy.ALLOW,
                                    preset = rule?.preset ?: ThrottlePreset.KB64,
                                    customBytesPerSecond = rule?.customBytesPerSecond,
                                )
                            },
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                setState {
                    copy(statusMessage =
                        "Error leyendo las políticas guardadas. No se aplicaron rutas nuevas.")
                }
            }
        }
    }

    private fun observeDns() {
        viewModelScope.launch(dispatchers.io) {
            try {
                dns.policies.collectLatest { value ->
                    setState {
                        copy(
                            dnsEnabled = if (dnsDirty) dnsEnabled else value.active,
                            dnsDomainsDraft = if (dnsDirty) dnsDomainsDraft
                                else value.blocked.sorted().joinToString("\n"),
                            dnsSavedCount = value.blocked.size,
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                setState {
                    copy(dnsStatusMessage =
                        "No se pudieron leer las reglas DNS; el motor experimental no se activó.")
                }
            }
        }
    }

    private fun observeVipAndSession() {
        viewModelScope.launch {
            vip.vipState.collectLatest { current ->
                setState { copy(vip = current) }
            }
        }
        viewModelScope.launch {
            sessions.sessionState.collectLatest { current ->
                setState {
                    copy(isGameSessionActive = current !is SessionState.Idle)
                }
            }
        }
    }

    private fun startVipTicker() {
        viewModelScope.launch {
            uiSubscriptionCount.collectLatest { watchers ->
                if (watchers > 0) {
                    while (isActive) {
                        vip.refreshFromMemoryClock()
                        delay(1_000L)
                    }
                }
            }
        }
    }

    override fun onIntent(intent: VpnContract.Intent) {
        when (intent) {
            VpnContract.Intent.RefreshApps -> loadApps()
            is VpnContract.Intent.SelectTab ->
                setState { copy(selectedTab = intent.tab) }
            is VpnContract.Intent.UpdateSearch ->
                setState { copy(searchQuery = intent.query) }
            is VpnContract.Intent.ToggleAppBlock ->
                saveAppPolicy(intent.packageName,
                    if (intent.blocked) AppNetPolicy.BLOCK else AppNetPolicy.ALLOW)
            is VpnContract.Intent.SetAppPolicy ->
                saveAppPolicy(intent.packageName, intent.policy)
            is VpnContract.Intent.SetThrottlePreset ->
                saveThrottlePreset(intent.packageName, intent.preset)
            is VpnContract.Intent.UpdateCustomRateDraft ->
                setState {
                    copy(customRateDrafts =
                        customRateDrafts + (intent.packageName to
                            intent.draft.take(MAX_CUSTOM_DIGITS)))
                }
            is VpnContract.Intent.SaveCustomRate ->
                saveCustomRate(intent.packageName)
            is VpnContract.Intent.ToggleMasterVpn ->
                toggleVpn(intent.enable)
            VpnContract.Intent.StartHybridVpn -> requestHybridVpn()
            is VpnContract.Intent.SelectHybridDebugApp -> setState {
                copy(hybridDebugSelectedPackage = intent.packageName,
                    hybridDebugAcknowledged = false,
                    hybridDebugNativeRequested = false,
                    hybridDebugNativeMixedRequested = false)
            }
            is VpnContract.Intent.AcknowledgeHybridDebug -> setState {
                copy(hybridDebugAcknowledged = intent.checked)
            }
            is VpnContract.Intent.SetHybridDebugNative -> setState {
                copy(hybridDebugNativeRequested = intent.checked,
                    hybridDebugNativeMixedRequested =
                        intent.checked && hybridDebugNativeMixedRequested,
                    hybridDebugAcknowledged = false)
            }
            is VpnContract.Intent.SetHybridDebugNativeMixed -> setState {
                copy(hybridDebugNativeMixedRequested =
                    intent.checked && hybridDebugNativeRequested,
                    hybridDebugAcknowledged = false)
            }
            VpnContract.Intent.StartHybridDebug -> requestHybridDebugVpn()
            VpnContract.Intent.OnVpnPermissionGranted -> {
                val request = pendingConsent
                pendingConsent = ConsentRequest.NONE
                when (request) {
                    ConsentRequest.DEBUG_BLOCK -> startDebugVpnInternal()
                    ConsentRequest.HYBRID -> startHybridVpnInternal()
                    ConsentRequest.DEBUG_HYBRID -> startHybridDebugInternal()
                    ConsentRequest.BLOCK -> startVpnInternal(currentState.blockedPackages)
                    ConsentRequest.NONE -> Unit // stale result after STOP/process recreation
                }
            }
            VpnContract.Intent.OnVpnPermissionDenied -> {
                pendingConsent = ConsentRequest.NONE
                setState { copy(statusMessage = "Android rechazó el permiso VPN.") }
            }
            is VpnContract.Intent.SelectDebugApp ->
                setState {
                    copy(debugSelectedPackage = intent.packageName,
                        debugAcknowledged = false)
                }
            is VpnContract.Intent.SetDebugAcknowledged ->
                setState { copy(debugAcknowledged = intent.checked) }
            VpnContract.Intent.StartDebugVpn -> startDebugVpn()
            VpnContract.Intent.StopDebugVpn -> {
                if (BuildConfig.DEBUG && currentState.debugTestActive)
                    requestStop()
            }
            VpnContract.Intent.BlockAllDisplayed ->
                saveBatch(AppNetPolicy.BLOCK)
            VpnContract.Intent.AllowAllDisplayed ->
                saveBatch(AppNetPolicy.ALLOW)
            VpnContract.Intent.ClearAllBlocks ->
                editPolicies { policies.setBlockedPackages(emptySet()) }
            is VpnContract.Intent.SetDnsEnabled ->
                setState { copy(dnsEnabled = intent.enabled, dnsDirty = true) }
            is VpnContract.Intent.UpdateDnsDomainsDraft ->
                setState {
                    copy(dnsDomainsDraft = intent.draft.take(MAX_DNS_DRAFT_CHARS),
                        dnsDirty = true)
                }
            VpnContract.Intent.SaveDnsSettings -> saveDnsSettings()
            VpnContract.Intent.RefreshVip ->
                refreshVipFromServer()
        }
    }

    private fun loadApps() {
        viewModelScope.launch(dispatchers.io) {
            setState { copy(isLoading = true) }
            try {
                val saved = policies.snapshot()
                val visible = policies.visibleInternetApplications().map { app ->
                    val rule = saved[app.packageName]
                    VpnAppItem(
                        packageName = app.packageName,
                        label = app.label,
                        isSystem = app.systemApp,
                        blockEligible = app.blockEligible,
                        policy = rule?.policy ?: AppNetPolicy.ALLOW,
                        preset = rule?.preset ?: ThrottlePreset.KB64,
                        customBytesPerSecond = rule?.customBytesPerSecond,
                    )
                }.sortedWith(compareBy<VpnAppItem> { !it.isBlocked }
                    .thenBy { it.label.lowercase() })
                setState {
                    copy(
                        isLoading = false,
                        allApps = visible,
                        blockedPackages = saved.values
                            .filter { it.policy == AppNetPolicy.BLOCK }
                            .mapTo(linkedSetOf()) { it.packageName },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                setState {
                    copy(
                        isLoading = false,
                        statusMessage = "No se pudo leer la biblioteca de aplicaciones. " +
                            "Android puede limitar la visibilidad de paquetes.",
                    )
                }
            }
        }
    }

    private fun saveAppPolicy(packageName: String, policy: AppNetPolicy) {
        val app = currentState.allApps.firstOrNull { it.packageName == packageName }
        if (app == null) {
            setState { copy(statusMessage = "Aplicación no verificada o no visible.") }
            return
        }
        if (policy == AppNetPolicy.BLOCK && !app.blockEligible) {
            setState { copy(statusMessage =
                "BLOCK no permite aplicaciones del sistema, UID compartidos o identidades sin verificar.") }
            return
        }
        editPolicies {
            val stored = policies.snapshot()[packageName]
            policies.setRule(
                AppNetRule(
                    packageName = packageName,
                    policy = policy,
                    preset = stored?.preset ?: ThrottlePreset.KB64,
                    customBytesPerSecond = stored?.customBytesPerSecond,
                ),
            )
        }
    }

    private fun saveThrottlePreset(
        packageName: String, preset: ThrottlePreset,
    ) {
        if (currentState.allApps.none { it.packageName == packageName }) return
        editPolicies {
            val stored = policies.snapshot()[packageName]
            val custom = stored?.customBytesPerSecond
                ?: ThrottlePreset.KB64.bytesPerSecond
            policies.setRule(
                AppNetRule(
                    packageName = packageName,
                    policy = AppNetPolicy.THROTTLE,
                    preset = preset,
                    customBytesPerSecond = if (preset == ThrottlePreset.CUSTOM)
                        custom else stored?.customBytesPerSecond,
                ),
            )
        }
    }

    private fun saveCustomRate(packageName: String) {
        if (currentState.allApps.none { it.packageName == packageName }) return
        val draft = currentState.customRateDrafts[packageName]
            ?: (currentState.allApps.firstOrNull {
                it.packageName == packageName
            }?.customBytesPerSecond ?: 65536).toString()
        val rate = draft.toIntOrNull()
        if (rate == null || rate !in AppNetRule.MIN_CUSTOM_RATE..
                AppNetRule.MAX_CUSTOM_RATE) {
            setState {
                copy(statusMessage = "Velocidad personalizada fuera de rango (1024–16777216 B/s).")
            }
            return
        }
        editPolicies {
            policies.setRule(
                AppNetRule(
                    packageName = packageName,
                    policy = AppNetPolicy.THROTTLE,
                    preset = ThrottlePreset.CUSTOM,
                    customBytesPerSecond = rate,
                ),
            )
        }
    }

    private fun saveBatch(policy: AppNetPolicy) {
        val shown = currentState.displayedApps
        if (shown.isEmpty()) return
        if (policy == AppNetPolicy.BLOCK && shown.any { !it.blockEligible }) {
            setState { copy(statusMessage =
                "Bloqueo masivo cancelado: hay aplicaciones del sistema o UID sin verificar.") }
            return
        }
        val selected = shown.mapTo(linkedSetOf()) { it.packageName }
        editPolicies { policies.setPoliciesForPackages(selected, policy) }
    }

    private fun editPolicies(
        persist: suspend () -> Unit,
    ) {
        viewModelScope.launch(dispatchers.io) {
            policyMutation.withLock {
                if (NetBlockerVpnService.status.value.forwardingSupported) {
                    setState { copy(statusMessage =
                        "Detén la VPN híbrida antes de cambiar reglas de aplicaciones.") }
                    return@withLock
                }
                if (currentState.debugTestActive) {
                    setState { copy(statusMessage =
                        "Detén la prueba VPN BLOCK antes de cambiar políticas.") }
                    return@withLock
                }
                if (NetBlockerVpnService.isTemporary(context)) {
                    setState {
                        copy(statusMessage =
                            "La VPN temporal pertenece a la partida. Edita las reglas al terminar.")
                    }
                    return@withLock
                }
                if (NetBlockerVpnService.status.value.vipGraceActive) {
                    setState {
                        copy(statusMessage =
                            "La gracia VIP mantiene la protección actual hasta el fin de la partida.")
                    }
                    return@withLock
                }
                setState { copy(savingRules = true) }
                try {
                    persist()
                    val blocked = policies.blockedPackages()
                    // Legacy journal is used by GameSessionExtras. The
                    // DataStore revision is authoritative for user policy.
                    NetBlockerVpnService.saveBlocked(context, blocked)
                    if (NetBlockerVpnService.status.value.running) {
                        // Rebuild routes explicitly; Builder application
                        // lists cannot be modified on a live interface.
                        NetBlockerVpnService.startOrUpdate(context, blocked)
                    }
                    setState {
                        copy(
                            blockedPackages = blocked,
                            statusMessage =
                                "Preferencias guardadas. Solo BLOCK dispone de motor VPN activo; " +
                                "THROTTLE y ALLOW siguen pendientes de validación.",
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    setState {
                        copy(statusMessage =
                            "No se pudieron aplicar todas las reglas. " +
                            "Comprueba las políticas y el estado de la VPN.")
                    }
                } finally {
                    setState { copy(savingRules = false) }
                }
            }
        }
    }

    private fun saveDnsSettings() {
        viewModelScope.launch(dispatchers.io) {
            dnsMutation.withLock {
                val enabled = currentState.dnsEnabled
                val raw = currentState.dnsDomainsDraft
                setState { copy(savingDns = true) }
                try {
                    val suffixes = raw.split('\n', ',', ';')
                        .asSequence().map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .toSet()
                    dns.replace(enabledByUser = enabled, suffixes = suffixes)
                    setState {
                        copy(
                            savingDns = false,
                            dnsDirty = false,
                            dnsSavedCount = suffixes.size,
                            dnsStatusMessage =
                                if (vpnActive && forwardingAvailable &&
                                    enabled && suffixes.isNotEmpty())
                                    "DNS guardado. El filtro local se aplicará " +
                                        "al túnel experimental activo; " +
                                        "DoT/DoH no se interceptan."
                                else
                                    "DNS guardado. El modo DNS de producción " +
                                        "permanece desactivado hasta certificar " +
                                        "el transporte híbrido.",
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    setState {
                        copy(savingDns = false,
                            dnsStatusMessage = "Dominio inválido o error de DataStore. " +
                                "No se modificó la configuración DNS.")
                    }
                }
            }
        }
    }

    private fun refreshVipFromServer() {
        viewModelScope.launch(dispatchers.io) {
            try {
                if (vip.isBackendConfigured) vip.synchronize()
                else vip.refreshFromMemoryClock()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Never manufacture access or discard a still-valid
                // server-verified, monotonic-clock cache on network error.
                vip.refreshFromMemoryClock()
                setState {
                    copy(statusMessage =
                        "No se pudo consultar el pase VIP en el servidor. " +
                        "Se conserva el estado verificado disponible.")
                }
            }
        }
    }

    /** One-app, consent-driven BLOCK verification for debug APKs only. */
    private fun startDebugVpn() {
        pendingConsent = ConsentRequest.NONE
        if (!BuildConfig.DEBUG) return
        if (!currentState.debugAcknowledged || currentState.vpnActive ||
            currentState.isGameSessionActive) {
            setState { copy(statusMessage =
                "Confirma el aviso, finaliza la partida y detén otra VPN primero.") }
            return
        }
        val target = currentState.debugSelectedPackage
        if (target == null || currentState.allApps.none {
                it.packageName == target && it.blockEligible
            }) {
            setState { copy(statusMessage =
                "Selecciona una aplicación de usuario para bloquear durante la prueba.") }
            return
        }
        if (VpnService.prepare(context) != null) {
            pendingConsent = ConsentRequest.DEBUG_BLOCK
            emitEffect(VpnContract.Effect.RequestVpnPermission)
        } else startDebugVpnInternal()
    }

    private fun startDebugVpnInternal() {
        if (!BuildConfig.DEBUG) return
        if (!currentState.debugAcknowledged || currentState.vpnActive ||
            currentState.isGameSessionActive ||
            NetBlockerVpnService.isTemporary(context) ||
            VpnService.prepare(context) != null) {
            setState { copy(statusMessage =
                "No se inició: revisa el permiso VPN, la sesión y la confirmación.") }
            return
        }
        val target = currentState.debugSelectedPackage ?: return
        if (currentState.allApps.none {
                it.packageName == target && it.blockEligible
            }) return
        try {
            NetBlockerVpnService.startDebugTest(context, target)
            setState { copy(statusMessage =
                "Solicitada prueba BLOCK de una app; esperando confirmación del servicio.") }
        } catch (_: Exception) {
            setState { copy(statusMessage =
                "No se pudo iniciar la prueba VPN. Revisa el permiso de Android.") }
        }
    }

    /**
     * Hybrid launch is explicit. Saving ALLOW/THROTTLE preferences alone
     * can never capture an app. Real-device/protocol certification is
     * mandatory and cannot be replaced by a successful Gradle build.
     */
    private fun requestHybridVpn() {
        pendingConsent = ConsentRequest.NONE
        if (!currentState.hybridCertified ||
            android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
            setState { copy(statusMessage =
                "VPN híbrida preparada en código, pendiente de validación Android y protocolos.") }
            return
        }
        if (currentState.vpnActive || currentState.isGameSessionActive ||
            NetBlockerVpnService.isTemporary(context)) {
            setState { copy(statusMessage =
                "Detén la VPN anterior y finaliza la partida antes de cambiar de modo.") }
            return
        }
        if (!vip.refreshFromMemoryClock().isUnlocked) {
            setState { copy(statusMessage = "Se necesita un pase VIP válido.") }
            return
        }
        if (VpnService.prepare(context) != null) {
            pendingConsent = ConsentRequest.HYBRID
            emitEffect(VpnContract.Effect.RequestVpnPermission)
        } else startHybridVpnInternal()
    }

    private fun startHybridVpnInternal() {
        if (!currentState.hybridCertified ||
            android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q ||
            VpnService.prepare(context) != null ||
            !vip.refreshFromMemoryClock().isUnlocked ||
            currentState.vpnActive ||
            NetBlockerVpnService.isTemporary(context)) {
            setState { copy(statusMessage =
                "No se inició: la certificación, el permiso o el pase VIP no son válidos.") }
            return
        }
        viewModelScope.launch(dispatchers.io) {
            try {
                val rules = policies.snapshot()
                require(rules.values.any {
                    it.policy == AppNetPolicy.BLOCK ||
                        it.policy == AppNetPolicy.THROTTLE ||
                        it.policy == AppNetPolicy.ALLOW
                }) { "Configura al menos una regla VPN antes de continuar." }
                NetBlockerVpnService.startHybridWhenValidated(context)
                setState { copy(statusMessage =
                    "Inicio híbrido solicitado. Esperando verificación de Android y del transporte.") }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                setState { copy(statusMessage =
                    error.message ?: "No se pudo solicitar la VPN híbrida.") }
            }
        }
    }

    /** Explicit, time-boxed, debug-only trial; no fake certification. */
    private fun requestHybridDebugVpn() {
        pendingConsent = ConsentRequest.NONE
        val selected = currentState.hybridDebugSelectedPackage
        val eligible = selected != null && currentState.allApps.any { app ->
            app.packageName == selected && app.blockEligible &&
                (app.policy == AppNetPolicy.ALLOW ||
                    app.policy == AppNetPolicy.THROTTLE)
        }
        if (!BuildConfig.DEBUG || !currentState.hybridDebugAcknowledged ||
            !eligible ||
            (currentState.hybridDebugNativeRequested &&
                android.os.Build.VERSION.SDK_INT <
                    android.os.Build.VERSION_CODES.R) ||
            (currentState.hybridDebugNativeMixedRequested &&
                !currentState.hybridDebugNativeRequested) ||
            currentState.vpnActive ||
            currentState.isGameSessionActive ||
            android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q ||
            NetBlockerVpnService.isTemporary(context)) {
            setState { copy(statusMessage =
                "Elige una app ALLOW/THROTTLE, acepta el riesgo y detén otras sesiones VPN.") }
            return
        }
        // This is not a VIP grant. Consent creates only a short-lived
        // single-app diagnostic lease in a debug APK.
        if (VpnService.prepare(context) != null) {
            pendingConsent = ConsentRequest.DEBUG_HYBRID
            emitEffect(VpnContract.Effect.RequestVpnPermission)
        } else startHybridDebugInternal()
    }

    private fun startHybridDebugInternal() {
        if (!BuildConfig.DEBUG ||
            android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q ||
            (currentState.hybridDebugNativeRequested &&
                android.os.Build.VERSION.SDK_INT <
                    android.os.Build.VERSION_CODES.R) ||
            (currentState.hybridDebugNativeMixedRequested &&
                !currentState.hybridDebugNativeRequested) ||
            !currentState.hybridDebugAcknowledged ||
            currentState.isGameSessionActive || currentState.vpnActive ||
            NetBlockerVpnService.isTemporary(context) ||
            VpnService.prepare(context) != null) {
            setState { copy(statusMessage = "La prueba híbrida ya no está autorizada.") }
            return
        }
        val target = currentState.hybridDebugSelectedPackage ?: return
        if (currentState.allApps.none {
                it.packageName == target && it.blockEligible &&
                    (it.policy == AppNetPolicy.ALLOW ||
                        it.policy == AppNetPolicy.THROTTLE)
            }) {
            setState { copy(statusMessage = "Aplicación no elegible para la prueba.") }
            return
        }
        viewModelScope.launch(dispatchers.io) {
            try {
                val rule = policies.snapshot()[target]
                check(rule != null &&
                    (rule.policy == AppNetPolicy.ALLOW ||
                        rule.policy == AppNetPolicy.THROTTLE)) {
                    "Guarda primero ALLOW o THROTTLE para la aplicación."
                }
                check(HybridDebugAuthorization.arm(target)) {
                    "No se pudo generar el permiso local de diagnóstico."
                }
                NetBlockerVpnService.startHybridDebugExperiment(
                    context, target, currentState.hybridDebugNativeRequested,
                    currentState.hybridDebugNativeMixedRequested)
                setState { copy(statusMessage =
                    if (currentState.hybridDebugNativeMixedRequested)
                        "Diagnóstico mixto solicitado: todas las reglas verificadas, máximo 3 minutos."
                    else "Prueba híbrida solicitada: una app, 3 minutos como máximo.") }
            } catch (cancelled: CancellationException) {
                HybridDebugAuthorization.revoke()
                throw cancelled
            } catch (error: Exception) {
                HybridDebugAuthorization.revoke()
                setState { copy(statusMessage =
                    error.message ?: "La prueba híbrida no pudo iniciarse.") }
            }
        }
    }

    private fun requestStop() {
        pendingConsent = ConsentRequest.NONE
        setState { copy(statusMessage = "Solicitando cierre de la VPN…") }
        viewModelScope.launch(dispatchers.io) {
            val confirmed = NetBlockerVpnService.stopAndAwait(context)
            if (!confirmed) {
                setState { copy(statusMessage = "No se confirmó el cierre de la VPN; vuelve a intentar detenerla.") }
            } else if (!NetBlockerVpnService.status.value.running) {
                setState { copy(statusMessage = "VPN detenida.") }
            }
        }
    }

    private fun toggleVpn(enable: Boolean) {
        pendingConsent = ConsentRequest.NONE
        if (!enable) {
            requestStop()
            return
        }
        if (!vip.refreshFromMemoryClock().isUnlocked) {
            setState {
                copy(statusMessage =
                    "La VPN gaming requiere un pase VIP confirmado por el servidor.")
            }
            return
        }
        if (currentState.blockedPackages.isEmpty()) {
            setState {
                copy(statusMessage = context.getString(R.string.vpn_select_apps_first))
            }
            return
        }
        if (VpnService.prepare(context) != null) {
            pendingConsent = ConsentRequest.BLOCK
            emitEffect(VpnContract.Effect.RequestVpnPermission)
        } else {
            startVpnInternal(currentState.blockedPackages)
        }
    }

    private fun startVpnInternal(blocked: Set<String>) {
        if (!vip.refreshFromMemoryClock().isUnlocked) {
            setState { copy(statusMessage = "El pase VIP expiró antes de iniciar la VPN.") }
            return
        }
        // UI permission result is not authoritative. The service checks
        // VpnService.prepare again immediately before opening its TUN.
        if (VpnService.prepare(context) != null) {
            setState { copy(statusMessage = "Android no ha autorizado la VPN.") }
            return
        }
        viewModelScope.launch(dispatchers.io) {
            try {
                val saved = policies.blockedPackages()
                require(saved.isNotEmpty()) { "No hay aplicaciones bloqueadas." }
                require(saved == blocked) {
                    "La lista de aplicaciones cambió. Confirma de nuevo."
                }
                NetBlockerVpnService.startOrUpdate(context, saved)
                setState {
                    copy(statusMessage =
                        "Inicio solicitado; esperando confirmación del servicio VPN.")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                setState {
                    copy(statusMessage =
                        "No se pudo solicitar la VPN. Revisa permisos, VIP y políticas.")
                }
            }
        }
    }

    private companion object {
        const val MAX_DNS_DRAFT_CHARS = 16_384
        const val MAX_CUSTOM_DIGITS = 12
    }
}
