package com.thapp.gamebooster.infrastructure.system_apis

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.Manifest
import com.thapp.gamebooster.BuildConfig
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationCompat
import com.thapp.gamebooster.MainActivity
import com.thapp.gamebooster.R
import com.thapp.gamebooster.engines.vpn.PacketRefuser
import com.thapp.gamebooster.engines.vpn.relay.HybridVpnTransportCoordinator
import com.thapp.gamebooster.engines.vpn.relay.HybridVpnServiceAssembler
import com.thapp.gamebooster.engines.vpn.relay.HybridDebugAuthorization
import com.thapp.gamebooster.engines.vpn.policy.VpnForwardingPolicyVerifier
import com.thapp.gamebooster.engines.vpn.dns.DnsPrivacyPolicyRepository
import com.thapp.gamebooster.core.net.VpnTransportReadiness
import com.thapp.gamebooster.core.net.VpnBlockScopePolicy
import com.thapp.gamebooster.core.net.VipTunnelDecision
import com.thapp.gamebooster.core.net.vipTunnelDecision
import com.thapp.gamebooster.ads.vip.VipManager
import com.thapp.gamebooster.engines.whitelist.NeverOptimizeList
import com.thapp.gamebooster.session.GameSessionManager
import com.thapp.gamebooster.session.profile.GameProfileRepository
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import java.nio.ByteBuffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

// VPN interface prefixes, packet parsing and bounded service scheduling.
private const val LBVPN_IPV4_PREFIX_LENGTH = 30
private const val LBVPN_IPV6_PREFIX_LENGTH = 128
private const val LBVPN_NETWORK_RETRY_DELAY_MS = 1_000L
private const val LBVPN_SERVICE_RETRY_DELAY_MS = 5_000L
private const val LBVPN_BUFFER_PADDING_BYTES = 64
private const val LBVPN_IP_VERSION_SHIFT = 4
private const val LBVPN_IP_VERSION_MASK = 0x0F
private const val LBVPN_IP_VERSION_V4 = 4
private const val LBVPN_IP_VERSION_V6 = 6
private const val LBVPN_COUNTER_WINDOW_MS = 1_000L
private const val LBVPN_MIN_LINK_MTU = 1_280
private const val LBVPN_MAX_LINK_MTU = 9_000
private const val LBVPN_MAX_AWAIT_TIMEOUT_MS = 15_000L


@AndroidEntryPoint
@android.annotation.SuppressLint("UseKtx")
open class LoopbackVpnFirewallService : VpnService() {
    @Inject lateinit var vip: VipManager
    @Inject lateinit var sessions: GameSessionManager
    @Inject lateinit var profiles: GameProfileRepository
    @Inject lateinit var neverOptimize: NeverOptimizeList
    @Inject lateinit var forwardingVerifier: VpnForwardingPolicyVerifier
    @Inject lateinit var dnsPrivacyPolicies: DnsPrivacyPolicyRepository
    @Inject lateinit var networkPolicies: com.thapp.gamebooster.engines.vpn.policy.AppNetPolicyRepository

    private val lifetime = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var vipMonitor: Job? = null
    private var sessionEndMonitor: Job? = null
    private var debugExpiry: Job? = null
    private var hybridLaunch: Job? = null
    private var hybridStatistics: Job? = null
    private var hybridDebugExpiry: Job? = null
    private var hybridDebugRunning = false
    private var hybridSession: HybridVpnServiceAssembler.Session? = null
    private var hybridStarting = false
    private var debugTestRunning = false
    private var vpnInterface: ParcelFileDescriptor? = null
    private var activeBlockedPackages: Set<String> = emptySet()
    // The future full TCP/UDP transport may attach its protected UDP relay
    // here. BLOCK-only sessions must NOT instantiate or start the relay:
    // doing so would bypass app-scoped BLOCK policies.
    // The full proxy stays absent until instrumented validation. When
    // enabled later, this ONE owner will close TCP, UDP and the TUN writer.
    private var hybridTransport: HybridVpnTransportCoordinator? = null
    @Volatile private var generation = 0
    @Volatile private var sinkActive = false
    private var sinkInput: ParcelFileDescriptor? = null
    private var sinkOutput: ParcelFileDescriptor? = null
    private var sinkThread: Thread? = null
    private var commandRevision = 0L

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val commandTicket = ++commandRevision
        // STOP is a user action and must work even if VIP expired or the
        // TUN permission has just been revoked.
        if (intent != null && (intent.action == ACTION_STOP || intent.action == ACTION_STOP_TEMPORARY)) {
            val token = intent.getStringExtra(EXTRA_STOP_TOKEN)
            // Re-check ownership WHEN Android delivers the command. A delayed
            // temporary cleanup must never stop a manually owned tunnel.
            val stopped = if (intent.action == ACTION_STOP_TEMPORARY && !isTemporary(this)) {
                if (!mutableStatus.value.running && !hybridStarting) stopSelfResult(startId)
                true
            } else runCatching { stopTunnel() }.getOrElse { error ->
                mutableStatus.update { it.copy(error = "No se pudo cerrar la VPN: ${error.javaClass.simpleName}") }
                false
            }
            val shutdown = hybridShutdown
            if (token != null) {
                if (shutdown == null) pendingStops.remove(token)?.complete(stopped)
                else shutdown.invokeOnCompletion { failure ->
                    pendingStops.remove(token)?.complete(stopped && failure == null)
                }
            }
            return START_NOT_STICKY
        }
        if (hybridShutdown?.isCompleted == false) {
            mutableStatus.update { it.copy(error = "Espera a que termine el cierre de la VPN anterior.") }
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_DEBUG_TEST) {
            return startDebugTest(intent)
        }
        if (intent?.action == ACTION_START_HYBRID) {
            return startHybridTunnel()
        }
        if (intent?.action == ACTION_START_HYBRID_DEBUG) {
            val target = intent.getStringExtra(EXTRA_HYBRID_DEBUG_PACKAGE)
                ?: run {
                    if (vpnInterface == null && !hybridStarting && hybridSession == null) stopSelfResult(startId)
                    return START_NOT_STICKY
                }
            return startHybridTunnel(
                debugExperimentPackage = target,
                debugNativeRequested = intent.getBooleanExtra(
                    EXTRA_HYBRID_DEBUG_NATIVE, false),
                debugNativeMixedRequested = intent.getBooleanExtra(
                    EXTRA_HYBRID_DEBUG_MIXED, false),
                debugDisposableLabRequested = intent.getBooleanExtra(
                    EXTRA_HYBRID_DEBUG_LAB_ONLY, false),
            )
        }
        if (hybridStarting || hybridSession != null) {
            mutableStatus.update {
                it.copy(error = "Detén la VPN híbrida antes de iniciar BLOCK.")
            }
            return START_NOT_STICKY
        }
        val temporary = prefs(this).getBoolean(KEY_TEMPORARY, false)
        val requested = intent?.getStringArrayListExtra(EXTRA_PACKAGES)?.toSet()
        val restartedTemporary = intent == null && temporary
        val packages = requested ?: emptySet()

        // No local debug flag or foreground service permission can
        // manufacture a VIP grant: the signed backend cache is authoritative.
        if (!vip.isVipEffectiveForCurrentSession &&
            !(mutableStatus.value.running && !sessions.isSessionIdle())) {
            mutableStatus.update {
                it.copy(error = "La VPN requiere un pase VIP válido.")
            }
            cleanupAndStop()
            return START_NOT_STICKY
        }
        if (!promoteToForeground(packages.size)) {
            mutableStatus.update { it.copy(error = getString(R.string.vpn_error_generic)) }
            cleanupAndStop()
            return START_NOT_STICKY
        }

        if (restartedTemporary) {

            cleanupAndStop()
            return START_NOT_STICKY
        }
        if (intent == null) {
            lifetime.launch {
                try {
                    val restored = withContext(Dispatchers.IO) { networkPolicies.blockedPackages() }
                    if (commandTicket == commandRevision) startTunnel(restored)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (commandTicket == commandRevision) {
                        mutableStatus.update { it.copy(error = "No se pudieron recuperar las reglas VPN guardadas.") }
                        cleanupAndStop()
                    }
                }
            }
        } else {
            startTunnel(packages)
        }
        return if (temporary) START_NOT_STICKY else START_STICKY
    }

    /**
     * Production hybrid entry point. It is wired to the existing single
     * Android VpnService but remains disabled until BOTH external
     * certification gates are backed by real tests. A separately marked
     * single-app debug experiment is limited to three minutes. The
     * experiment does not set either production certification flag.
     */
    private fun startHybridTunnel(
        debugExperimentPackage: String? = null,
        debugNativeRequested: Boolean = false,
        debugNativeMixedRequested: Boolean = false,
        debugDisposableLabRequested: Boolean = false,
    ): Int {
        val experiment = debugExperimentPackage != null
        if ((debugNativeRequested && (!experiment || !BuildConfig.DEBUG)) ||
            (debugNativeMixedRequested && !debugNativeRequested) ||
            (debugDisposableLabRequested &&
                (!BuildConfig.DEBUG || !debugNativeMixedRequested ||
                    debugExperimentPackage != "com.thapp.gamebooster.vpnprobe"))) {
            mutableStatus.update {
                it.copy(error = "El motor nativo solo admite una prueba DEBUG.")
            }
            return START_NOT_STICKY
        }
        if (vpnInterface != null || hybridSession != null ||
            hybridLaunch?.isActive == true || debugTestRunning) {
            mutableStatus.update {
                it.copy(error = "Detén la VPN anterior antes de iniciar el modo híbrido.")
            }
            return START_NOT_STICKY
        }
        // Pre-Android 10: allow ONLY the isolated, debug-only native probe
        // on a generic emulator. Production hybrid and mixed capture remain
        // blocked until per-API certification proves forwarding is safe.
        val legacyIsolatedLab = BuildConfig.DEBUG && experiment &&
            debugNativeRequested && !debugNativeMixedRequested &&
            !debugDisposableLabRequested &&
            debugExperimentPackage == "com.thapp.gamebooster.vpnprobe" &&
            Build.FINGERPRINT.contains("generic", ignoreCase = true)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && !legacyIsolatedLab) {
            return START_NOT_STICKY
        }
        val hybridRejected = if (experiment) {
            !BuildConfig.DEBUG ||
                !HybridDebugAuthorization.isValidFor(debugExperimentPackage) ||
                !com.thapp.gamebooster.core.net.AppNetRule.isValidPackage(
                    debugExperimentPackage) ||
                debugExperimentPackage == packageName ||
                neverOptimize.isExempt(debugExperimentPackage) ||
                profiles.allProfiles().any { it.packageName == debugExperimentPackage }
        } else {
            !BuildConfig.VPN_HYBRID_PROTOCOL_VALIDATED ||
                !BuildConfig.VPN_HYBRID_DEVICE_VALIDATED
        }
        if (hybridRejected) {
            mutableStatus.update {
                it.copy(error =
                    "El transporte híbrido necesita validación de protocolos y dispositivo Android 10 o superior.")
            }
            cleanupAndStop()
            return START_NOT_STICKY
        }
        val accessGranted = if (experiment)
            HybridDebugAuthorization.isValidFor(debugExperimentPackage)
        else vip.isVipEffectiveForCurrentSession
        if (isTemporary(this) || !sessions.isSessionIdle() ||
            VpnService.prepare(this) != null || !accessGranted ||
            anotherVpnIsActive()) {
            mutableStatus.update {
                it.copy(error = if (experiment)
                    "Diagnóstico: falta autorización local, permiso de Android o red validada."
                else "VPN híbrida: permiso, red, pase VIP o sesión temporal no admitidos.")
            }
            cleanupAndStop()
            return START_NOT_STICKY
        }
        hybridStarting = true
        hybridDebugRunning = experiment
        if (!promoteToForeground(0)) {
            hybridStarting = false
            mutableStatus.update { it.copy(error = getString(R.string.vpn_error_generic)) }
            cleanupAndStop()
            return START_NOT_STICKY
        }
        val ticket = ++generation
        val assembler = HybridVpnServiceAssembler(
            forwardingVerifier, dnsPrivacyPolicies)
        hybridLaunch = lifetime.launch {
            try {
                // A stop/revoke invalidates the ticket. Complete the handoff
                // so a newly established TUN is always explicitly closed.
                val result = withContext(NonCancellable) {
                    assembler.establishAndStart(
                    service = this@LoopbackVpnFirewallService,
                    createBuilder = { Builder() },
                    sessionLabel = if (experiment)
                        "Gamebooster VPN - experimental"
                    else getString(R.string.vpn_title),
                    configuredMtu = selectTunnelMtu(),
                    expectedIpv4Address = V4_ADDRESS,
                    expectedIpv6Address = V6_ADDRESS,
                    readiness = {
                        if (ticket != generation) VpnTransportReadiness()
                        else hybridReadiness(debugExperimentPackage)
                    },
                    debugExperimentPackage = debugExperimentPackage,
                    debugNativeRequested = debugNativeRequested,
                    debugNativeMixedRequested = debugNativeMixedRequested,
                    debugDisposableLabRequested = debugDisposableLabRequested,
                    onFatal = { error ->
                        lifetime.launch {
                            if (ticket == generation) {
                                mutableStatus.update {
                                    it.copy(error = error.message ?: "Fallo del transporte híbrido.")
                                }
                                cleanupAndStop()
                            }
                        }
                    },
                    )
                }
                if (ticket != generation || !isActive) {
                    if (result is HybridVpnServiceAssembler.Result.Started) {
                        withContext(NonCancellable + Dispatchers.IO) { result.session.close() }
                    }
                    return@launch
                }
                hybridStarting = false
                when (result) {
                    is HybridVpnServiceAssembler.Result.Rejected -> {
                        mutableStatus.update { it.copy(error = result.reason) }
                        cleanupAndStop()
                    }
                    is HybridVpnServiceAssembler.Result.Started -> {
                        hybridSession = result.session
                        val session = result.session
                        mutableStatus.update {
                            it.copy(
                                running = true,
                                blockedCount = session.blockedPackages.size,
                                error = null,
                                debugTestActive = false,
                                hybridExperimentActive = experiment,
                                forwardingSupported = true,
                                bandwidthThrottlingSupported =
                                    !debugNativeRequested ||
                                        session.throttledUidCount > 0,
                                vipGraceActive = false,
                            )
                        }
                        runCatching {
                            getSystemService(NotificationManager::class.java)
                                ?.notify(NOTIFICATION_ID,
                                    buildNotification(session.capturedPackages.size))
                        }
                        beginHybridGameWatcher(session)
                        // A debug lab lease is not a fake server-backed VIP.
                        // Its own short timer and runtime readiness watch it.
                        if (!experiment) beginVipGraceWatcher()
                        if (experiment) {
                            hybridDebugExpiry?.cancel()
                            hybridDebugExpiry = lifetime.launch {
                                delay(HYBRID_DEBUG_TIMEOUT_MILLIS)
                                if (hybridSession === session) stopTunnel()
                            }
                        }
                        hybridStatistics = lifetime.launch {
                            while (isActive && ticket == generation) {
                                delay(LBVPN_NETWORK_RETRY_DELAY_MS)
                                val snapshot = session.runtime.snapshot()
                                if (!snapshot.running) {
                                    mutableStatus.update {
                                        it.copy(error = "El transporte VPN híbrido se detuvo.")
                                    }
                                    cleanupAndStop()
                                    break
                                }
                                val transport = snapshot.transport
                                val native = snapshot.native
                                mutableStatus.update {
                                    it.copy(
                                        refusedConnections =
                                            (transport?.explicitlyRefusedReplies ?: 0L) +
                                                (native?.refusedLocally ?: 0L),
                                        droppedPackets =
                                            (transport?.repliesDropped ?: 0L) +
                                            (transport?.malformedPacketsRejected ?: 0L) +
                                            (transport?.fragmentsRejected ?: 0L) +
                                            (transport?.ipv6ExtensionsRejected ?: 0L) +
                                            (native?.dropped ?: 0L),
                                        inspectedBytes =
                                            snapshot.input?.receivedBytes ?:
                                                native?.inspectedBytes ?: 0L,
                                        activeTcpConnections = transport?.tcpConnections ?: 0,
                                        activeUdpFlows = transport?.udpFlows ?: 0,
                                        dnsCacheHits = transport?.dnsCacheHits ?: 0L,
                                        dnsBlockedDomains = transport?.dnsBlockedDomains ?: 0L,
                                        shapedUploadBytes =
                                            (transport?.qosUploadBytes ?: 0L) +
                                                (native?.shapedUploadBytes ?: 0L),
                                        shapedDownloadBytes =
                                            (transport?.qosDownloadBytes ?: 0L) +
                                                (native?.shapedDownloadBytes ?: 0L),
                                        limitedUidCount =
                                            transport?.qosLimitedUids ?:
                                                native?.limitedUidCount ?: 0,
                                    )
                                }
                            }
                        }
                    }
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (ticket == generation) {
                    hybridStarting = false
                    mutableStatus.update {
                        it.copy(error = error.message ?: "No se pudo iniciar la VPN híbrida.")
                    }
                    cleanupAndStop()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun hybridReadiness(
        debugExperimentPackage: String? = null,
    ): VpnTransportReadiness =
        VpnTransportReadiness(
            userConsentedToVpn = VpnService.prepare(this) == null,
            // In the debug lab ONLY, this flag represents the specific
            // in-memory test lease rather than a VIP entitlement.
            vipAuthorized = if (debugExperimentPackage != null)
                HybridDebugAuthorization.isValidFor(debugExperimentPackage)
            else vip.isVipEffectiveForCurrentSession,
            // The assembler verifies the policy and exact allowlist only
            // after preparing the scope and establishing Android TUN.
            protocolCoverageValidated = BuildConfig.VPN_HYBRID_PROTOCOL_VALIDATED,
            instrumentedDeviceValidated = BuildConfig.VPN_HYBRID_DEVICE_VALIDATED,
        )

    /**
     * An isolated debug-only diagnostic, not a VIP grant or general VPN
     * forwarding mode. Android still owns the consent dialog. A single,
     * verified non-system app is routed through the existing BLOCK sink.
     */
    private fun startDebugTest(intent: Intent): Int {
        if (vpnInterface != null || hybridSession != null || hybridStarting) {
            mutableStatus.update {
                it.copy(error = "Detén primero la VPN que está activa.")
            }
            return START_NOT_STICKY
        }
        if (!BuildConfig.DEBUG || !sessions.isSessionIdle() ||
            isTemporary(this) || VpnService.prepare(this) != null) {
            mutableStatus.update {
                it.copy(error = "Prueba no disponible: finaliza la sesión o autoriza Android.")
            }
            cleanupAndStop()
            return START_NOT_STICKY
        }
        val target = intent.getStringExtra(EXTRA_DEBUG_PACKAGE)
        if (target == null || !isEligibleBlockedPackage(target)) {
            mutableStatus.update {
                it.copy(error = "Selecciona una aplicación de usuario con Internet para la prueba.")
            }
            cleanupAndStop()
            return START_NOT_STICKY
        }
        debugTestRunning = true
        if (!promoteToForeground(1)) {
            mutableStatus.update { it.copy(error = getString(R.string.vpn_error_generic)) }
            cleanupAndStop()
            return START_NOT_STICKY
        }
        startTunnel(setOf(target), debugMode = true)
        return START_NOT_STICKY
    }

    /**
     * A per-app Builder allowlist is ultimately routed by UID. Use the same
     * strict identity gate for production BLOCK and the debug-only test:
     * never accidentally capture a system or shared-UID companion app.
     */
    private fun isEligibleBlockedPackage(target: String): Boolean {
        if (!com.thapp.gamebooster.core.net.AppNetRule.isValidPackage(target) ||
            target == packageName || neverOptimize.isExempt(target) ||
            profiles.allProfiles().any { it.packageName == target }) return false
        val pm = packageManager
        val info = try {
            @Suppress("DEPRECATION")
            pm.getApplicationInfo(target, 0)
        } catch (_: Exception) { return false }
        val owners = runCatching { pm.getPackagesForUid(info.uid)?.toSet() }
            .getOrNull()
        return VpnBlockScopePolicy.isEligible(
            packageName = target,
            uid = info.uid,
            systemOrUpdatedSystem = info.flags and
                (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0,
            internetGranted = pm.checkPermission(Manifest.permission.INTERNET, target) ==
                PackageManager.PERMISSION_GRANTED,
            packagesForUid = owners,
        )
    }

    private fun startTunnel(
        blockedPackages: Set<String>,
        debugMode: Boolean = false,
    ) {

        if (VpnService.prepare(this) != null) {
            mutableStatus.update { it.copy(error = getString(R.string.vpn_error_permission_required)) }
            cleanupAndStop()
            return
        }

        if (vpnInterface == null && anotherVpnIsActive()) {
            mutableStatus.update { it.copy(error = getString(R.string.vpn_error_other_vpn)) }
            cleanupAndStop()
            return
        }

        var established: ParcelFileDescriptor? = null
        try {
            require(blockedPackages.size <= MAX_POLICY_APPLICATIONS &&
                blockedPackages.all {
                    com.thapp.gamebooster.core.net.AppNetRule.isValidPackage(it)
                }) {
                "Lista VPN demasiado grande o con paquetes inválidos."
            }
            // Keep the previous TUN alive while we validate the replacement.
            // Dropping the old interface first could briefly allow previously
            // blocked apps onto the physical network during a failed rebuild.
            if (blockedPackages.isEmpty()) {
                cleanupAndStop()
                return
            }

            val builder = Builder()
                .setSession(getString(R.string.vpn_title))
                .setMtu(selectTunnelMtu())
                .addAddress(V4_ADDRESS, LBVPN_IPV4_PREFIX_LENGTH)
                .addRoute("0.0.0.0", 0)
                .addAddress(V6_ADDRESS, LBVPN_IPV6_PREFIX_LENGTH)
                .addRoute("::", 0)

                .setBlocking(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false)

            // Android supports either an allowed OR a disallowed list,
            // never both. Route ONLY blocked packages through the sinkhole.
            // Therefore games, voice apps and other apps never enter TUN.
            // This avoids falsely promising a working THROTTLE proxy.
            val excludedPackages = profiles.allProfiles().mapTo(hashSetOf()) {
                it.packageName
            }
            val currentGame = sessions.sessionState.value
            when (currentGame) {
                is com.thapp.gamebooster.session.SessionState.Active ->
                    excludedPackages.add(currentGame.packageName)
                is com.thapp.gamebooster.session.SessionState.Ending ->
                    excludedPackages.add(currentGame.packageName)
                com.thapp.gamebooster.session.SessionState.Idle -> Unit
            }
            val routed = blockedPackages.asSequence()
                .filter { com.thapp.gamebooster.core.net.AppNetRule.isValidPackage(it) }
                .filter { it != packageName && it !in excludedPackages &&
                    !neverOptimize.isExempt(it) }
                .distinct().toList()
            if (routed.isEmpty()) {
                cleanupAndStop()
                return
            }
            // Do not silently drop unsafe entries and pretend the entire
            // requested policy was enforced. Preserve an existing TUN if
            // a replacement scope is rejected.
            require(routed.size == blockedPackages.size &&
                routed.all(::isEligibleBlockedPackage)) {
                "VPN BLOCK: algún paquete es del sistema, comparte UID, no es visible o está protegido."
            }
            for (pkg in routed) {
                // Fail the whole rebuild if the OS cannot enforce one entry:
                // silently ignoring packages would misreport protection.
                builder.addAllowedApplication(pkg)
            }
            val added = routed.size

            val fd = builder.establish()
            if (fd == null) {
                mutableStatus.update {
                    it.copy(error = getString(R.string.vpn_error_establish_failed))
                }
                if (vpnInterface == null) cleanupAndStop()
                return
            }
            established = fd
            closeInterface()
            vpnInterface = fd
            activeBlockedPackages = routed.toSet()
            refusedCounter.set(0L)
            droppedCounter.set(0L)
            inspectedCounter.set(0L)
            ipv4Counter.set(0L)
            ipv6Counter.set(0L)
            startSink(fd)
            mutableStatus.update {
                it.copy(
                    running = true, blockedCount = added, error = null,
                    vipGraceActive = false,
                    debugTestActive = debugMode,
                )
            }
            runCatching {
                getSystemService(NotificationManager::class.java)
                    ?.notify(NOTIFICATION_ID, buildNotification(added))
            }
            beginProtectedGameWatcher()
            if (debugMode) {
                debugExpiry?.cancel()
                debugExpiry = lifetime.launch {
                    delay(DEBUG_TEST_DURATION_MILLIS)
                    if (mutableStatus.value.debugTestActive) stopTunnel()
                }
            } else beginVipGraceWatcher()
        } catch (error: Exception) {
            mutableStatus.update {
                it.copy(error = error.message ?: getString(R.string.vpn_error_generic))
            }
            // Validation failure keeps the old TUN. Once establish() created
            // a replacement, however, a failed reader start must close it.
            if (established != null) {
                runCatching { established.close() }
                cleanupAndStop()
            } else if (vpnInterface == null) cleanupAndStop()
        }
    }

    /**
     * A captured application may later become a game. Do not route active
     * gameplay through an unanticipated policy, even after certification.
     */
    private fun beginHybridGameWatcher(
        session: HybridVpnServiceAssembler.Session,
    ) {
        sessionEndMonitor?.cancel()
        sessionEndMonitor = lifetime.launch {
            sessions.sessionState.collectLatest { state ->
                val game = when (state) {
                    is com.thapp.gamebooster.session.SessionState.Active ->
                        state.packageName
                    is com.thapp.gamebooster.session.SessionState.Ending ->
                        state.packageName
                    com.thapp.gamebooster.session.SessionState.Idle -> null
                }
                if (game != null && game in session.capturedPackages &&
                    hybridSession === session) {
                    mutableStatus.update { it.copy(
                        error = "VPN híbrida detenida: una app capturada inició una partida.")
                    }
                    stopTunnel()
                } else if (state is com.thapp.gamebooster.session.SessionState.Idle &&
                    mutableStatus.value.running && mutableStatus.value.vipGraceActive) {
                    stopTunnel()
                }
            }
        }
    }

    private fun beginProtectedGameWatcher() {
        sessionEndMonitor?.cancel()
        sessionEndMonitor = lifetime.launch {
            sessions.sessionState.collectLatest { state ->
                val activeGame = when (state) {
                    is com.thapp.gamebooster.session.SessionState.Active ->
                        state.packageName
                    is com.thapp.gamebooster.session.SessionState.Ending ->
                        state.packageName
                    com.thapp.gamebooster.session.SessionState.Idle -> null
                }
                if (activeGame != null && activeGame in activeBlockedPackages &&
                    mutableStatus.value.running) {
                    // An app selected for BLOCK may become a game after the
                    // tunnel was established. Never continue blocking gameplay.
                    mutableStatus.update {
                        it.copy(error = "VPN detenida: la app bloqueada inició una partida.")
                    }
                    stopTunnel()
                } else if (state is com.thapp.gamebooster.session.SessionState.Idle &&
                    mutableStatus.value.running && mutableStatus.value.vipGraceActive) {
                    stopTunnel()
                }
            }
        }
    }

    /** Re-check signed VIP entitlement every five seconds. */
    private fun beginVipGraceWatcher() {
        vipMonitor?.cancel()
        vipMonitor = lifetime.launch {
            while (isActive) {
                delay(LBVPN_SERVICE_RETRY_DELAY_MS)
                if (!mutableStatus.value.running) break
                val valid = runCatching {
                    vip.isVipEffectiveForCurrentSession
                }.getOrDefault(false)
                when (vipTunnelDecision(valid, !sessions.isSessionIdle())) {
                    VipTunnelDecision.KEEP_ACTIVE ->
                        mutableStatus.update { it.copy(vipGraceActive = false) }
                    VipTunnelDecision.GRACE_UNTIL_SESSION_END ->
                        mutableStatus.update { it.copy(vipGraceActive = true) }
                    VipTunnelDecision.STOP -> {
                        stopTunnel()
                        break
                    }
                }
            }
        }
    }

    private fun startSink(fd: ParcelFileDescriptor) {
        val input = ParcelFileDescriptor.dup(fd.fileDescriptor)
        val output = try { ParcelFileDescriptor.dup(fd.fileDescriptor) }
            catch (error: Exception) { input.close(); throw error }
        sinkInput = input
        sinkOutput = output
        val myGeneration = ++generation
        sinkActive = true
        try {
            sinkThread = Thread({ runSink(input, output, myGeneration) }, "gb-vpn-sink").apply {
                isDaemon = true
                start()
            }
        } catch (error: RuntimeException) {
            sinkActive = false
            runCatching { input.close() }
            runCatching { output.close() }
            sinkInput = null
            sinkOutput = null
            throw error
        }
    }

    /**
     * A TUN FileChannel is not a SelectableChannel on Android, therefore
     * Selector.register(TUN) is incorrect. One dedicated blocking reader
     * is used, with TWO preallocated direct packet buffers. No byte[]
     * or ByteBuffer allocation occurs in the packet-processing hot loop.
     *
     * This stage is a bounded, per-app BLACKHOLE. It never advertises
     * TCP/UDP relay or bandwidth shaping without a working NAT proxy.
     */
    private fun runSink(
        inputDescriptor: ParcelFileDescriptor,
        outputDescriptor: ParcelFileDescriptor,
        myGeneration: Int,
    ) {
        val inbound = ByteBuffer.allocateDirect(MTU + LBVPN_BUFFER_PADDING_BYTES)
        val outbound = ByteBuffer.allocateDirect(MTU + LBVPN_BUFFER_PADDING_BYTES)
        var windowStart = SystemClock.elapsedRealtime()
        var windowRefusals = 0
        var lastPublish = 0L
        try {
            ParcelFileDescriptor.AutoCloseInputStream(inputDescriptor).use { inputStream ->
                ParcelFileDescriptor.AutoCloseOutputStream(outputDescriptor).use { outputStream ->
                    val input = inputStream.channel
                    val output = outputStream.channel
                    while (sinkActive && myGeneration == generation) {
                        inbound.clear()
                        val length = input.read(inbound)
                        if (!sinkActive || myGeneration != generation) break
                        if (length < 0) break
                        if (length == 0) continue

                        inspectedCounter.addAndGet(length.toLong())
                        when ((inbound.get(0).toInt() ushr LBVPN_IP_VERSION_SHIFT) and LBVPN_IP_VERSION_MASK) {
                            LBVPN_IP_VERSION_V4 -> ipv4Counter.incrementAndGet()
                            LBVPN_IP_VERSION_V6 -> ipv6Counter.incrementAndGet()
                        }
                        val now = SystemClock.elapsedRealtime()
                        if (now - windowStart >= LBVPN_COUNTER_WINDOW_MS) {
                            windowStart = now
                            windowRefusals = 0
                        }
                        // Reset the direct buffer's LIMIT as well as position;
                        // absolute writes are checked against limit, not capacity.
                        outbound.clear()
                        val replySize = if (windowRefusals < MAX_REFUSALS_PER_SECOND) {
                            PacketRefuser.refusal(inbound, length, outbound)
                        } else 0
                        if (replySize > 0) {
                            outbound.position(0)
                            outbound.limit(replySize)
                            // One IP datagram per TUN write. A partial write cannot
                            // be retried as a second packet with a missing header.
                            val written = output.write(outbound)
                            if (written != replySize) throw IOException("Partial TUN IP datagram write")
                            windowRefusals++
                            refusedCounter.incrementAndGet()
                        } else {
                            droppedCounter.incrementAndGet()
                        }
                        if (now - lastPublish >= PUBLISH_INTERVAL_MS) {
                            lastPublish = now
                            publishCounters(myGeneration)
                        }
                    }
                }
            }
        } catch (error: IOException) {
            if (sinkActive && myGeneration == generation) {
                android.util.Log.w("GameboosterVPN", "TUN read/write stopped", error)
            }
        } catch (error: RuntimeException) {
            android.util.Log.e("GameboosterVPN", "TUN packet parser fault", error)
        } finally {
            runCatching { inputDescriptor.close() }
            runCatching { outputDescriptor.close() }
            publishCounters(myGeneration)
            if (myGeneration == generation && sinkActive) {
                lifetime.launch {
                    if (myGeneration == generation && sinkActive) {
                        mutableStatus.update {
                            it.copy(error = "El lector TUN dejó de responder.")
                        }
                        cleanupAndStop()
                    }
                }
            }
        }
    }

    private fun publishCounters(myGeneration: Int) {
        if (myGeneration != generation) return
        mutableStatus.update {
            if (!it.running) it else it.copy(
                refusedConnections = refusedCounter.get(),
                droppedPackets = droppedCounter.get(),
                inspectedBytes = inspectedCounter.get(),
                ipv4Packets = ipv4Counter.get(),
                ipv6Packets = ipv6Counter.get(),
            )
        }
    }

    private fun trackHybridShutdown(next: CompletableDeferred<Unit>) {
        val previous = hybridShutdown
        val combined = CompletableDeferred<Unit>()
        hybridShutdown = combined
        val remaining = java.util.concurrent.atomic.AtomicInteger(if (previous == null) 1 else 2)
        val failure = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
        val finished: (Throwable?) -> Unit = { error ->
            if (error != null) failure.compareAndSet(null, error)
            if (remaining.decrementAndGet() == 0) {
                val problem = failure.get()
                if (problem == null) combined.complete(Unit)
                else combined.completeExceptionally(problem)
            }
        }
        previous?.invokeOnCompletion(finished)
        next.invokeOnCompletion(finished)
    }

    private fun closeInterface() {
        val pendingLaunch = hybridLaunch
        pendingLaunch?.cancel()
        hybridLaunch = null
        if (pendingLaunch != null && !pendingLaunch.isCompleted) {
            // The assembler uses NonCancellable for ownership handoff. STOP
            // is not complete until that handoff closes any late TUN.
            val completion = CompletableDeferred<Unit>()
            trackHybridShutdown(completion)
            pendingLaunch.invokeOnCompletion { completion.complete(Unit) }
        }
        hybridStatistics?.cancel()
        hybridStatistics = null
        hybridDebugExpiry?.cancel()
        hybridDebugExpiry = null
        hybridDebugRunning = false
        HybridDebugAuthorization.revoke()
        val endingHybrid = hybridSession
        hybridSession = null
        hybridStarting = false
        if (endingHybrid != null) {
            // Immediately revoke packet routing; tear down relay worker
            // threads outside the main service lifecycle callback.
            runCatching { endingHybrid.tunnel.close() }
            val completion = CompletableDeferred<Unit>()
            trackHybridShutdown(completion)
            val teardown = Runnable {
                try {
                    endingHybrid.close()
                    completion.complete(Unit)
                } catch (error: Throwable) {
                    completion.completeExceptionally(error)
                }
            }
            try {
                Thread(teardown, "gb-vpn-hybrid-shutdown").apply { isDaemon = true; start() }
            } catch (_: RuntimeException) {
                // If thread creation is denied, release resources synchronously.
                teardown.run()
            }
        }
        hybridTransport?.close()
        hybridTransport = null
        vipMonitor?.cancel()
        vipMonitor = null
        sessionEndMonitor?.cancel()
        sessionEndMonitor = null
        debugExpiry?.cancel()
        debugExpiry = null
        debugTestRunning = false
        sinkActive = false
        generation++
        runCatching { sinkInput?.close() }
        runCatching { sinkOutput?.close() }
        sinkInput = null
        sinkOutput = null
        sinkThread?.interrupt()
        sinkThread = null
        runCatching { vpnInterface?.close() }
        vpnInterface = null
        activeBlockedPackages = emptySet()
    }

    /**
     * The link MTU is discovered at runtime; do not force a 1500-byte
     * TUN on a radio advertising a smaller MTU. The IPv6 mandatory
     * minimum is 1280; larger MTUs are clamped to our bounded buffers.
     */
    private fun selectTunnelMtu(): Int {
        val links = runCatching {
            val cm = getSystemService(ConnectivityManager::class.java)
                ?: return@runCatching null
            val network = cm.activeNetwork ?: return@runCatching null
            val props = cm.getLinkProperties(network) ?: return@runCatching null
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q)
                props.mtu
            else props.interfaceName?.let { name ->
                // API 24–28 lacks LinkProperties.getMtu().
                // Resolve the OS-provided physical interface or use the
                // existing conservative default when unavailable.
                java.net.NetworkInterface.getByName(name)?.mtu
            }
        }.getOrNull()
        return links?.takeIf { it in LBVPN_MIN_LINK_MTU..LBVPN_MAX_LINK_MTU }
            ?.coerceAtMost(MTU) ?: MTU
    }

    private fun anotherVpnIsActive(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        if (vpnInterface != null) return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    private fun cleanupAndStop(): Boolean {
        ++commandRevision
        closeInterface()
        refusedCounter.set(0)
        droppedCounter.set(0)
        inspectedCounter.set(0)
        ipv4Counter.set(0)
        ipv6Counter.set(0)
        mutableStatus.update {
            it.copy(
                running = false, blockedCount = 0,
                refusedConnections = 0, droppedPackets = 0,
                inspectedBytes = 0, ipv4Packets = 0, ipv6Packets = 0,
                vipGraceActive = false,
                debugTestActive = false,
                hybridExperimentActive = false,
                forwardingSupported = false,
                bandwidthThrottlingSupported = false,
                activeTcpConnections = 0, activeUdpFlows = 0,
                dnsCacheHits = 0L, dnsBlockedDomains = 0L,
                shapedUploadBytes = 0L, shapedDownloadBytes = 0L,
                limitedUidCount = 0,
            )
        }
        // Publish durable release only AFTER closing the interface. On
        // persistence failure the session journal stays pending for retry.
        val released = !isTemporary(this) ||
            prefs(this).edit().putBoolean(KEY_TEMPORARY, false).commit()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
        return released
    }

    private fun stopTunnel(): Boolean = cleanupAndStop()

    override fun onRevoke() {
        // Android may invoke this callback on a Binder thread. Serialize
        // teardown with onStartCommand/onDestroy on the main dispatcher.
        lifetime.launch { stopTunnel() }
    }

    override fun onDestroy() {
        ++commandRevision
        closeInterface()
        lifetime.cancel()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        mutableStatus.update {
            it.copy(running = false, blockedCount = 0,
                vipGraceActive = false, debugTestActive = false,
                hybridExperimentActive = false,
                forwardingSupported = false,
                bandwidthThrottlingSupported = false,
                activeTcpConnections = 0, activeUdpFlows = 0,
                dnsCacheHits = 0L, dnsBlockedDomains = 0L,
                shapedUploadBytes = 0L, shapedDownloadBytes = 0L,
                limitedUidCount = 0)
        }
        super.onDestroy()
    }

    private fun promoteToForeground(count: Int): Boolean {
        return runCatching {
            ensureChannel()
            val notification = buildNotification(count)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.isSuccess
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.vpn_title), NotificationManager.IMPORTANCE_LOW),
            )
        }
    }

    private fun buildNotification(count: Int): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, LoopbackVpnFirewallService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(when {
                debugTestRunning -> "Prueba BLOCK · Gamebooster"
                hybridDebugRunning -> "EXPERIMENTAL · VPN Gamebooster"
                hybridStarting -> "Preparando VPN híbrida · Gamebooster"
                hybridSession != null -> "VPN híbrida · Gamebooster"
                else -> getString(R.string.vpn_active_badge)
            })
            .setContentText(when {
                debugTestRunning -> "Solo una app durante 5 minutos"
                hybridDebugRunning && count == 0 ->
                    "Preparando prueba VPN · máximo 3 minutos · DETENER disponible"
                hybridDebugRunning && count > 1 ->
                    "$count apps capturadas · máximo 3 minutos · DETENER disponible"
                hybridDebugRunning -> "Una app · máximo 3 minutos · DETENER disponible"
                hybridStarting -> "Verificando red, reglas y túnel"
                hybridSession != null -> "TCP/UDP, DNS y cuotas por UID supervisados"
                else -> getString(R.string.vpn_notification_body, count)
            })
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .addAction(0, getString(R.string.vpn_turn_off), stop)
            .build()
    }

    companion object {
        const val ACTION_START = "com.thapp.gamebooster.vpn.START"
        const val ACTION_START_HYBRID = "com.thapp.gamebooster.vpn.START_HYBRID"
        const val ACTION_START_HYBRID_DEBUG = "com.thapp.gamebooster.vpn.START_HYBRID_DEBUG"
        const val EXTRA_HYBRID_DEBUG_PACKAGE = "hybrid_debug_package"
        private const val EXTRA_HYBRID_DEBUG_NATIVE = "hybrid_debug_native"
        private const val EXTRA_HYBRID_DEBUG_MIXED = "hybrid_debug_mixed"
        private const val EXTRA_HYBRID_DEBUG_LAB_ONLY = "hybrid_debug_lab_only"
        private const val HYBRID_DEBUG_TIMEOUT_MILLIS = 3L * 60_000L
        const val ACTION_DEBUG_TEST = "com.thapp.gamebooster.vpn.DEBUG_TEST"
        const val EXTRA_DEBUG_PACKAGE = "debug_test_package"
        private const val DEBUG_TEST_DURATION_MILLIS = 5L * 60_000L
        const val ACTION_STOP = "com.thapp.gamebooster.vpn.STOP"
        private const val ACTION_STOP_TEMPORARY = "com.thapp.gamebooster.vpn.STOP_TEMPORARY"
        private const val EXTRA_STOP_TOKEN = "stop_ack_token"
        @Volatile private var hybridShutdown: CompletableDeferred<Unit>? = null
        private val pendingStops = java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
        const val EXTRA_PACKAGES = "blocked_packages"
        private const val PREFS = "gb_vpn_blocker"
        private const val KEY_BLOCKED = "blocked_pkgs"
        private const val KEY_TEMPORARY = "gb3_temp_owner"
        private const val CHANNEL_ID = "gb_vpn_channel"
        private const val NOTIFICATION_ID = 1009
        private const val MTU = 1500
        private const val V4_ADDRESS = "10.215.173.1"
        private const val V6_ADDRESS = "fd00:1:fd00:1:fd00:1:fd00:1"
        private const val MAX_POLICY_APPLICATIONS = 512
        private const val MAX_REFUSALS_PER_SECOND = 200
        private const val PUBLISH_INTERVAL_MS = 500L

        private val mutableStatus = MutableStateFlow(VpnFirewallStatus())
        val status = mutableStatus.asStateFlow()
        private val refusedCounter = AtomicLong()
        private val droppedCounter = AtomicLong()
        private val inspectedCounter = AtomicLong()
        private val ipv4Counter = AtomicLong()
        private val ipv6Counter = AtomicLong()

        private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        fun loadBlocked(context: Context): Set<String> =
            prefs(context).getStringSet(KEY_BLOCKED, emptySet()).orEmpty()

        fun saveBlocked(context: Context, packages: Set<String>) {
            require(packages.size <= MAX_POLICY_APPLICATIONS)
            require(packages.all {
                com.thapp.gamebooster.core.net.AppNetRule.isValidPackage(it)
            })
            check(prefs(context).edit()
                .putStringSet(KEY_BLOCKED, packages.toSet()).commit()) {
                "No se pudieron persistir las reglas VPN."
            }
        }

        /** Debug-only opt-in. Mixed captures all verified policy apps. */
        fun startHybridDebugExperiment(
            context: Context, packageName: String, native: Boolean = false,
            mixed: Boolean = false, disposableLab: Boolean = false,
        ) {
            check(!mixed || native) {
                "El laboratorio mixto requiere el motor nativo."
            }
            check(BuildConfig.DEBUG) { "Solo se permite en compilación debug." }
            check(!disposableLab || (mixed && native &&
                packageName == "com.thapp.gamebooster.vpnprobe")) {
                "El laboratorio aislado exige las tres apps de prueba."
            }
            val legacyIsolatedLab = BuildConfig.DEBUG && native && !mixed &&
                !disposableLab && packageName == "com.thapp.gamebooster.vpnprobe" &&
                Build.FINGERPRINT.contains("generic", ignoreCase = true)
            check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q || legacyIsolatedLab) {
                "En Android 7-9 solo se admite el laboratorio nativo aislado."
            }
            check(com.thapp.gamebooster.core.net.AppNetRule
                .isValidPackage(packageName)) { "Paquete inválido." }
            check(!status.value.running && !isTemporary(context)) {
                "Detén la VPN anterior antes de la prueba."
            }
            check(VpnService.prepare(context) == null) {
                "Android no ha concedido permiso VPN."
            }
            check(HybridDebugAuthorization.isValidFor(packageName)) {
                "La autorización local de prueba caducó."
            }
            ContextCompat.startForegroundService(
                context,
                Intent(context, LoopbackVpnFirewallService::class.java)
                    .setAction(ACTION_START_HYBRID_DEBUG)
                    .putExtra(EXTRA_HYBRID_DEBUG_PACKAGE, packageName)
                    .putExtra(EXTRA_HYBRID_DEBUG_NATIVE, native)
                    .putExtra(EXTRA_HYBRID_DEBUG_MIXED, mixed)
                    .putExtra(EXTRA_HYBRID_DEBUG_LAB_ONLY, disposableLab),
            )
        }

        /** Only available after real protocol AND Android-device certification. */
        fun startHybridWhenValidated(context: Context) {
            check(!status.value.running) {
                "Detén el túnel VPN anterior antes de iniciar el híbrido."
            }
            check(BuildConfig.VPN_HYBRID_PROTOCOL_VALIDATED &&
                BuildConfig.VPN_HYBRID_DEVICE_VALIDATED) {
                "El transporte híbrido aún no está validado."
            }
            check(VpnService.prepare(context) == null) {
                "Android todavía no autorizó la VPN."
            }
            check(!isTemporary(context)) {
                "Finaliza la VPN temporal antes de cambiar de modo."
            }
            ContextCompat.startForegroundService(
                context,
                Intent(context, LoopbackVpnFirewallService::class.java)
                    .setAction(ACTION_START_HYBRID),
            )
        }

        fun startOrUpdate(context: Context, blocked: Set<String>) {
            check(!status.value.forwardingSupported) {
                "Detén el transporte híbrido antes de cambiar a BLOCK."
            }
            check(!isTemporary(context)) {
                "La VPN temporal pertenece a la sesión. Finaliza esa sesión antes de cambiarla."
            }
            prefs(context).edit().putBoolean(KEY_TEMPORARY, false).apply()
            saveBlocked(context, blocked)
            if (blocked.isEmpty()) {
                stop(context)
                return
            }
            val intent = Intent(context, LoopbackVpnFirewallService::class.java).apply {
                action = ACTION_START
                putStringArrayListExtra(EXTRA_PACKAGES, ArrayList(blocked))
            }
            ContextCompat.startForegroundService(context, intent)
        }

        
        /**
         * Only builds compiled with BuildConfig.DEBUG can request this
         * action, and the VpnService independently validates again.
         * Does not touch the persisted BLOCK rules or VIP clock.
         */
        fun startDebugTest(context: Context, packageName: String) {
            check(BuildConfig.DEBUG) { "No disponible en producción." }
            check(VpnService.prepare(context) == null) {
                "Android aún no concedió permiso VPN."
            }
            val intent = Intent(context, LoopbackVpnFirewallService::class.java).apply {
                action = ACTION_DEBUG_TEST
                putExtra(EXTRA_DEBUG_PACKAGE, packageName)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startTemporary(context: Context, blocked: Set<String>) {
            check(!status.value.forwardingSupported) {
                "Detén la VPN híbrida antes de iniciar la temporal."
            }
            require(blocked.isNotEmpty() &&
                blocked.size <= MAX_POLICY_APPLICATIONS &&
                blocked.all {
                    com.thapp.gamebooster.core.net.AppNetRule.isValidPackage(it)
                }) { "Invalid temporary VPN application policy." }
            val intent = Intent(context, LoopbackVpnFirewallService::class.java).apply {
                action = ACTION_START
                putStringArrayListExtra(EXTRA_PACKAGES, ArrayList(blocked))
            }
            check(prefs(context).edit()
                .putBoolean(KEY_TEMPORARY, true).commit()) {
                "No se pudo guardar la propiedad de la VPN temporal."
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (error: Exception) {
                prefs(context).edit().putBoolean(KEY_TEMPORARY, false).apply()
                throw error
            }
        }

        /** Persisted ownership marker; does not open or modify a VPN. */
        fun isTemporary(context: Context): Boolean =
            prefs(context).getBoolean(KEY_TEMPORARY, false)

        fun stopIfTemporary(context: Context) {
            if (!isTemporary(context)) return
            try {
                context.startService(Intent(context, LoopbackVpnFirewallService::class.java)
                    .setAction(ACTION_STOP_TEMPORARY))
            } catch (error: Exception) {
                mutableStatus.update { it.copy(error =
                    "No se pudo solicitar el cierre temporal: ${error.javaClass.simpleName}") }
            }
        }

        /** True only after the service processed STOP and released ownership. */
        suspend fun stopAndAwait(
            context: Context,
            temporaryOnly: Boolean = false,
            timeoutMillis: Long = 5_000L,
        ): Boolean {
            require(timeoutMillis in 1L..LBVPN_MAX_AWAIT_TIMEOUT_MS)
            if (temporaryOnly && !isTemporary(context)) return true
            val token = java.util.UUID.randomUUID().toString()
            val ready = CompletableDeferred<Boolean>()
            pendingStops[token] = ready
            return try {
                withContext(Dispatchers.Main.immediate) {
                    check(context.startService(Intent(context, LoopbackVpnFirewallService::class.java)
                        .setAction(if (temporaryOnly) ACTION_STOP_TEMPORARY else ACTION_STOP)
                        .putExtra(EXTRA_STOP_TOKEN, token)) != null)
                }
                withTimeoutOrNull(timeoutMillis) { ready.await() } == true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableStatus.update { it.copy(error = "Parada VPN pendiente: ${error.javaClass.simpleName}") }
                false
            } finally {
                pendingStops.remove(token)
            }
        }

        
        fun stop(context: Context) {
            // stopService() alone does not invoke onDestroy while Android's
            // VPN manager is still BOUND to VpnService. A stale TUN can then
            // remain active even after the UI has reported "inactive".
            // Deliver the explicit STOP action to the live service instead;
            // onStartCommand closes the TUN before publishing stopped state.
            val intent = Intent(context, LoopbackVpnFirewallService::class.java)
                .setAction(ACTION_STOP)
            try {
                context.startService(intent)
            } catch (error: Exception) {
                // Background start restrictions are possible on some OEMs.
                // Do not claim success: the VPN manager may still own the TUN.
                context.stopService(
                    Intent(context, LoopbackVpnFirewallService::class.java),
                )
                mutableStatus.update {
                    it.copy(error = "No se pudo confirmar la parada VPN: " +
                        error.javaClass.simpleName)
                }
            }
        }
    }
}
