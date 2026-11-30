package com.thapp.gamebooster.engines.vpn.relay

import android.net.VpnService
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.ParcelFileDescriptor
import com.thapp.gamebooster.BuildConfig
import com.thapp.gamebooster.core.net.VpnTransportReadiness
import com.thapp.gamebooster.core.net.VpnHybridPreflight
import com.thapp.gamebooster.engines.vpn.dns.DnsPrivacyPolicyRepository
import com.thapp.gamebooster.engines.vpn.policy.VpnForwardingPolicyVerifier
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One-shot assembler for the planned full per-app VPN. Owns the *entire*
 * builder allowlist and the tunnel until the service takes ownership.
 *
 * This is deliberately separate from the production BLOCK-only sink.
 * It can only start when every honest readiness predicate is true,
 * including completed device tests. No builder flag or debug intent may
 * silently manufacture those results.
 *
 * The verified captured set can contain BLOCK, ALLOW and THROTTLE at once.
 * BYPASS and unselected packages remain outside the Android TUN. None of
 * these capabilities may be advertised as validated without phone tests.
 */
class HybridVpnServiceAssembler(
    private val verifier: VpnForwardingPolicyVerifier,
    private val dnsPolicies: DnsPrivacyPolicyRepository,
) {
    class Session internal constructor(
        val tunnel: ParcelFileDescriptor,
        val runtime: HybridVpnSessionRuntime,
        val capturedPackages: Set<String>,
        val blockedPackages: Set<String>,
        val throttledUidCount: Int,
    ) : Closeable {
        override fun close() {
            try { runtime.close() } finally { runCatching { tunnel.close() } }
        }
    }

    sealed interface Result {
        data class Started(val session: Session) : Result
        data class Rejected(val reason: String) : Result
    }

    /**
     * @param createBuilder Must return a NEW service-owned Builder for this
     * attempt. The assembler adds the exact verifier-derived allowlist.
     * No network/policy changes are allowed between Builder and activation.
     */
    suspend fun establishAndStart(
        service: VpnService,
        createBuilder: () -> VpnService.Builder,
        sessionLabel: String,
        configuredMtu: Int,
        expectedIpv4Address: String,
        expectedIpv6Address: String,
        readiness: () -> VpnTransportReadiness,
        onFatal: (IOException) -> Unit,
        debugExperimentPackage: String? = null,
        debugNativeRequested: Boolean = false,
        debugNativeMixedRequested: Boolean = false,
        debugDisposableLabRequested: Boolean = false,
    ): Result = withContext(Dispatchers.IO) {
        if ((debugNativeRequested &&
            (!BuildConfig.DEBUG || debugExperimentPackage == null)) ||
            (debugNativeMixedRequested && !debugNativeRequested) ||
            (debugDisposableLabRequested &&
                (!BuildConfig.DEBUG || !debugNativeMixedRequested ||
                    debugExperimentPackage != "com.thapp.gamebooster.vpnprobe"))) {
            return@withContext Result.Rejected(
                "El motor nativo solo admite diagnóstico DEBUG explícito.")
        }
        if (configuredMtu !in 1280..1500) {
            return@withContext Result.Rejected("MTU del túnel fuera de rango.")
        }
        if (VpnService.prepare(service) != null ||
            !certifiedPreflight(readiness, debugExperimentPackage)) {
            return@withContext Result.Rejected(
                "Permisos, VIP o validaciones del transporte incompletas.")
        }
        val v4 = runCatching { InetAddress.getByName(expectedIpv4Address).address }
            .getOrNull()
        val v6 = runCatching { InetAddress.getByName(expectedIpv6Address).address }
            .getOrNull()
        if (v4?.size != 4 || v6?.size != 16) {
            return@withContext Result.Rejected("Direcciones TUN no válidas.")
        }
        val underlayDns = currentPhysicalDns(service)
            ?: return@withContext Result.Rejected(
                "No se encontró una red física validada con servidores DNS.")
        val scope = try {
            when {
                debugDisposableLabRequested -> verifier.prepareMixedDisposableLabScope(
                    setOf(
                        "com.thapp.gamebooster.vpnprobe",
                        "com.thapp.gamebooster.vpnprobe.laballow",
                        "com.thapp.gamebooster.vpnprobe.labblock",
                    )
                )
                debugNativeMixedRequested -> verifier.prepareMixedScope()
                debugExperimentPackage != null ->
                    verifier.prepareSingleDebugScope(debugExperimentPackage)
                else -> verifier.prepareMixedScope()
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return@withContext Result.Rejected(
            "No hay políticas VPN admitidas y verificadas.")
        if (debugNativeRequested &&
            ((!debugNativeMixedRequested &&
                (scope.capturedPackages != setOf(debugExperimentPackage) ||
                    scope.blockedPackages.isNotEmpty())) ||
                (debugNativeMixedRequested &&
                    debugExperimentPackage !in scope.capturedPackages))) {
            verifier.revoke()
            return@withContext Result.Rejected(
                "No se verificaron las aplicaciones y reglas del túnel nativo.")
        }
        val dnsRules = try {
            dnsPolicies.snapshot()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            verifier.revoke()
            throw cancelled
        } catch (_: Exception) {
            verifier.revoke()
            return@withContext Result.Rejected("No se pudo consultar la política DNS.")
        }
        if (VpnService.prepare(service) != null ||
            !certifiedPreflight(readiness, debugExperimentPackage)) {
            verifier.revoke()
            return@withContext Result.Rejected("Permisos o validación revocados.")
        }

        val fd = try {
            val builder = createBuilder()
                .setSession(sessionLabel)
                .setMtu(configuredMtu)
                .addAddress(expectedIpv4Address, 30)
                .addAddress(expectedIpv6Address, 128)
                .addRoute("0.0.0.0", 0)
                .addRoute("::", 0)
                .setBlocking(true)
            // Use ONLY DNS servers provided by the current validated
            // physical network. Never hardcode a public resolver or
            // silently override the user's Android Private DNS settings.
            for (server in underlayDns.second) builder.addDnsServer(server)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                builder.setMetered(false)
            // Android Builder permits either included OR excluded packages.
            // Applying exactly this captured set leaves BYPASS/other apps
            // on the normal network. Never silently skip a missing package.
            for (pkg in scope.capturedPackages.sorted()) {
                builder.addAllowedApplication(pkg)
            }
            builder.establish()
        } catch (_: Exception) {
            null
        }
        if (fd == null) {
            verifier.revoke()
            return@withContext Result.Rejected(
                "Android no pudo establecer el túnel con la lista exacta.")
        }

        val runtime = try {
            HybridVpnSessionRuntime(
                service = service,
                tun = fd,
                configuredMtu = configuredMtu,
                expectedIpv4Address = v4,
                expectedIpv6Address = v6,
                appliedPackages = scope.capturedPackages,
                scope = scope,
                verifier = verifier,
                dnsRules = dnsRules,
                dnsPolicyUpdates = dnsPolicies.policies,
                // The exact scope and Builder allowlist exist only NOW.
                // Do not claim they were applied during preflight.
                readiness = {
                    VpnHybridPreflight.afterInstalledAllowlist(
                        evidence = readiness(),
                        verifiedScope = verifier.currentMutationRevisionMatches(scope),
                        exactAllowedPackages = true,
                    )
                },
                onFatal = onFatal,
                debugExperiment = debugExperimentPackage != null,
                debugNativeRequested = debugNativeRequested,
                debugNativeMixedRequested = debugNativeMixedRequested,
            )
        } catch (_: Exception) {
            null
        }
        val runtimeReady = try {
            runtime != null && runtime.start() &&
                runtime.snapshot().underlayNetworkHandle == underlayDns.first
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            // Never orphan an already established Android TUN if startup
            // suspends, is cancelled, or a platform callback throws.
            runtime?.close()
            runCatching { fd.close() }
            verifier.revoke()
            throw cancelled
        } catch (_: Exception) {
            false
        }
        if (!runtimeReady) {
            runtime?.close()
            runCatching { fd.close() }
            verifier.revoke()
            return@withContext Result.Rejected(
                "No se activaron el lector, la red validada y los relés.")
        }
        Result.Started(Session(
            fd, checkNotNull(runtime),
            capturedPackages = scope.capturedPackages,
            blockedPackages = scope.blockedPackages,
            throttledUidCount = scope.throttleRatesByUid.size,
        ))
    }

    /**
     * The network is sampled BEFORE establishing the TUN: afterwards
     * ConnectivityManager.activeNetwork may identify our VPN itself.
     * If it changes during startup, runtime's epoch is compared below
     * and the attempt is torn down rather than forwarding with stale DNS.
     */
    private fun currentPhysicalDns(service: VpnService): Pair<Long, List<InetAddress>>? {
        val cm = service.getSystemService(ConnectivityManager::class.java)
            ?: return null
        val network = cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(network) ?: return null
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ||
            !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return null
        val links = cm.getLinkProperties(network) ?: return null
        val servers = links.dnsServers.asSequence()
            .filter { !it.isAnyLocalAddress && !it.isMulticastAddress &&
                !it.isLoopbackAddress && !it.isLinkLocalAddress }
            .distinct()
            .take(MAX_DNS_SERVERS)
            .toList()
        if (servers.isEmpty()) return null
        return network.networkHandle to servers
    }

    /** Device/protocol evidence must exist before touching the TUN.
     *  The UID policy and actual Builder allowlist are verified later. */
    private fun certifiedPreflight(
        readiness: () -> VpnTransportReadiness,
        debugExperimentPackage: String?,
    ): Boolean = runCatching {
        val state = readiness()
        if (debugExperimentPackage == null) VpnHybridPreflight.mayCreateTun(state)
        else com.thapp.gamebooster.BuildConfig.DEBUG &&
            com.thapp.gamebooster.core.net.AppNetRule.isValidPackage(
                debugExperimentPackage) &&
            VpnHybridPreflight.mayCreateDebugTunnel(state)
    }.getOrDefault(false)

    private companion object {
        const val MAX_DNS_SERVERS = 4
    }
}
