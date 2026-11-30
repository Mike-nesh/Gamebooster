package com.thapp.gamebooster.engines.vpn.relay

import android.net.ConnectivityManager
import android.net.Network
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.thapp.gamebooster.BuildConfig
import com.thapp.gamebooster.core.net.DnsDomainRules
import com.thapp.gamebooster.core.net.NativeTunPolicyGate
import com.thapp.gamebooster.core.net.UidBandwidthLimiter
import com.thapp.gamebooster.core.net.UnderlayMtuEpoch
import com.thapp.gamebooster.engines.vpn.policy.VpnForwardingPolicyVerifier
import hev.htproxy.TProxyService
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Debug-only, explicitly opted-in mixed BLOCK/ALLOW/THROTTLE backend.
 *
 * The release source set contains only a disabled stub. Original Android
 * TUN bytes never enter lwIP without validation by NativeTunPolicyGate.
 * SOCKS5 UDP is carried inside the authenticated TCP connection (CMD 5).
 * Native THROTTLE charges actual TUN IP datagrams written to native/TUN.
 * Native underlay-wire shaping and physical-device certification are separate.
 */
internal object NativeDebugVpnBackend {
    fun start(
        service: VpnService,
        tunnel: ParcelFileDescriptor,
        mtu: Int,
        ipv4Source: ByteArray,
        ipv6Source: ByteArray,
        captured: Set<String>,
        scope: VpnForwardingPolicyVerifier.Scope,
        verifier: VpnForwardingPolicyVerifier,
        physicalNetwork: Network,
        epoch: UnderlayMtuEpoch,
        expectedGeneration: Long,
        rules: DnsDomainRules,
        ready: () -> Boolean,
        onFatal: (IOException) -> Unit,
        mixed: Boolean = false,
    ): NativeDebugVpnSession? {
        // Pre-API 30 diagnostics are permitted only through the service's
        // isolated emulator/probe gate; no release VPN is enabled here.
        if (!BuildConfig.DEBUG ||
            mtu !in 1280..1500 || !runCatching { ready() }.getOrDefault(false) ||
            captured.isEmpty() || captured != scope.capturedPackages ||
            (!mixed && (captured.size != 1 ||
                scope.blockedPackages.isNotEmpty())) ||
            runCatching { TProxyService.TProxyIsRunning() }.getOrDefault(true))
            return null

        val link = epoch.snapshot()
        if (!link.validated || link.generation != expectedGeneration ||
            link.networkHandle != physicalNetwork.networkHandle) return null
        val cm = service.getSystemService(ConnectivityManager::class.java)
            ?: return null
        val physicalDns = cm.getLinkProperties(physicalNetwork)?.dnsServers
            ?.filter {
                !it.isAnyLocalAddress && !it.isLoopbackAddress &&
                    !it.isLinkLocalAddress && !it.isMulticastAddress
            }?.toSet() ?: return null
        if (physicalDns.isEmpty()) return null

        val limiter = UidBandwidthLimiter()
        if (!verifier.installHybridVerified(
                scope, captured, fullTransportReady = true, limiter = limiter))
            return null
        val authorized = {
            runCatching { ready() }.getOrDefault(false) &&
                verifier.isScopeStillCurrent(scope.revision) &&
                epoch.snapshot().let {
                    it.validated && it.generation == expectedGeneration &&
                        it.networkHandle == physicalNetwork.networkHandle
                }
        }
        val dns = AtomicReference(rules)
        var gateway: ProtectedLocalSocks5Gateway? = null
        var config: File? = null
        var bridge: NativeTunPacketBridge? = null
        try {
            val binder = VerifiedUnderlaySocketBinder(
                service, physicalNetwork, epoch, expectedGeneration)
            gateway = ProtectedLocalSocks5Gateway(
                binder, authorized, { dns.get() }, { physicalDns })
            if (!authorized()) throw IOException("VPN scope was revoked.")
            val localPort = gateway.start()
            val creds = gateway.credentials
            config = File.createTempFile(
                "gamebooster-native-lab-", ".yml", service.cacheDir)
            // Private cache; no credential goes into logs, intents or UI.
            config.writeText(
                "tunnel:\n  name: tun0\n  mtu: $mtu\n" +
                    "  ipv4: ${InetAddress.getByAddress(ipv4Source).hostAddress}\n" +
                    "  ipv6: '${InetAddress.getByAddress(ipv6Source).hostAddress}'\n" +
                    "  icmp: 'off'\n" +
                    "socks5:\n  address: 127.0.0.1\n  port: $localPort\n" +
                    "  udp: 'tcp'\n  username: '${creds.username}'\n" +
                    "  password: '${creds.password}'\n" +
                    // Baseline window; changes require reproducible stress evidence.
                    "misc:\n  max-session-count: 64\n" +
                    "  tcp-buffer-size: 1048576\n" +
                    "  task-stack-size: 573440\n  log-level: error\n"
            )
            val legacyDnsServers = if (!mixed && Build.VERSION.SDK_INT in 24..28 &&
                captured == setOf("com.thapp.gamebooster.vpnprobe")) physicalDns
            else emptySet()
            val gate = NativeTunPolicyGate(
                ipv4Source, ipv6Source, mtu,
                ready = authorized,
                classifyTcp = {
                    verifier.classifyTcp(it, transportReady = authorized(),
                        expectedRevision = scope.revision)
                },
                classifyUdp = {
                    verifier.classifyUdp(it, transportReady = authorized(),
                        expectedRevision = scope.revision,
                        legacyDnsServers = legacyDnsServers)
                },
                reserveLimited = { uid, bytes, upload ->
                    limiter.reserveDatagram(uid,
                        if (upload) UidBandwidthLimiter.Direction.UPLOAD
                        else UidBandwidthLimiter.Direction.DOWNLOAD, bytes)
                },
                limitConfigured = limiter::hasLimit,
                completeLimited = { uid, bytes, upload, delivered ->
                    val direction = if (upload)
                        UidBandwidthLimiter.Direction.UPLOAD
                    else UidBandwidthLimiter.Direction.DOWNLOAD
                    if (delivered) {
                        limiter.commitDatagram(uid, direction, bytes)
                    } else {
                        limiter.refundDatagram(uid, direction, bytes)
                    }
                },
            )
            val filePath = config.absolutePath
            bridge = NativeTunPacketBridge(
                tunnel, mtu, gate, authorized,
                startNative = { fd -> runCatching {
                    TProxyService.TProxyStartService(filePath, fd)
                }.getOrDefault(false) },
                stopNative = {
                    runCatching { TProxyService.TProxyStopService() }
                },
                fatal = onFatal,
            )
            if (!authorized() || !bridge.start())
                throw IOException("Native TUN transport refused startup.")
            return Session(bridge, gateway, config, dns, authorized,
                verifier, scope.revision, limiter, binder)
        } catch (error: Exception) {
            // Debug-only diagnostic: record type and call site, never log
            // credentials, destination URLs or tunnel configuration data.
            android.util.Log.w("GBVpnLab", "native backend failure: " +
                error.javaClass.simpleName + " at " +
                (error.stackTrace.firstOrNull()?.methodName ?: "unknown"))
            runCatching { bridge?.close() }
            runCatching { gateway?.close() }
            runCatching { config?.delete() }
            verifier.revokeIfRevision(scope.revision)
            return null
        }
    }

    private class Session(
        private val bridge: NativeTunPacketBridge,
        private val gateway: ProtectedLocalSocks5Gateway,
        private val config: File,
        private val rules: AtomicReference<DnsDomainRules>,
        private val ready: () -> Boolean,
        private val verifier: VpnForwardingPolicyVerifier,
        private val revision: Long,
        private val limiter: UidBandwidthLimiter,
        private val binder: VerifiedUnderlaySocketBinder,
    ) : NativeDebugVpnSession {
        private val closed = AtomicBoolean(false)
        override fun isOperational(): Boolean =
            !closed.get() && ready() && bridge.stats().active &&
                runCatching { TProxyService.TProxyIsRunning() }.getOrDefault(false)
        override fun snapshot(): NativeTunPacketBridge.Stats {
            val qos = limiter.snapshot()
            return bridge.stats().copy(
                shapedUploadBytes = qos.uploadBytes,
                shapedDownloadBytes = qos.downloadBytes,
                limitedUidCount = qos.configuredUids,
            )
        }
        override fun updateDnsRules(rules: DnsDomainRules) {
            if (!closed.get()) this.rules.set(rules)
        }
        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            verifier.revokeIfRevision(revision)
            // DEBUG-only on-device evidence. Numeric counters only: no
            // destinations, app data, credentials, IPs or per-user history.
            runCatching {
                val tun = bridge.stats()
                val socks = gateway.snapshot()
                val rawNative = runCatching { TProxyService.TProxyGetStats() }
                    .getOrDefault(longArrayOf())
                fun nativeAt(index: Int) = rawNative.getOrNull(index) ?: -1L
                File(config.parentFile, "vpn-native-dataplane-final.txt").writeText(
                    "inspected=${tun.inspectedBytes}\n" +
                    "forwardedBytes=${tun.forwardedBytes}\n" +
                    "deliveredBytes=${tun.deliveredBytes}\n" +
                    "nativeTunInputPackets=${nativeAt(0)}\n" +
                    "nativeTunInputBytes=${nativeAt(1)}\n" +
                    "nativeTunOutputPackets=${nativeAt(2)}\n" +
                    "nativeTunOutputBytes=${nativeAt(3)}\n" +
                    "forwarded=${tun.forwardedToNative}\n" +
                    "delivered=${tun.deliveredToAndroid}\n" +
                    "dropped=${tun.dropped}\n" +
                    "ingressDenied=${tun.ingressDenied}\n" +
                    "ingressSourceRejected=${tun.rejectedIngressSource}\n" +
                    "ingressUnsupportedRejected=${tun.rejectedIngressProtocol}\n" +
                    "ingressPolicyRejected=${tun.rejectedIngressPolicy}\n" +
                    "nativeRepliesDenied=${tun.nativeRepliesDenied}\n" +
                    "allowedReplyQueueDrops=${tun.allowedReplyQueueDrops}\n" +
                    "nativeWriteBackpressureRetries=${tun.nativeWriteBackpressureRetries}\n" +
                    "nativeReplyMalformed=${tun.nativeReplyMalformed}\n" +
                    "nativeReplyMissingIpv4Flow=${tun.nativeReplyMissingIpv4Flow}\n" +
                    "nativeReplyMissingIpv6Flow=${tun.nativeReplyMissingIpv6Flow}\n" +
                    "nativeReplyExpired=${tun.nativeReplyExpired}\n" +
                    "nativeReplyNotReady=${tun.nativeReplyNotReady}\n" +
                    "nativeReplyUnsupportedProtocol=${tun.nativeReplyUnsupportedProtocol}\n" +
                    "nativeReplyTooBig=${tun.nativeReplyTooBig}\n" +
                    "nativeReplyBadPreflight=${tun.nativeReplyBadPreflight}\n" +
                    "nativeReplyBadTcp=${tun.nativeReplyBadTcp}\n" +
                    "nativeReplyBadUdp=${tun.nativeReplyBadUdp}\n" +
                    "nativeReplyFragment=${tun.nativeReplyFragment}\n" +
                    "nativeReplyIpv6Extension=${tun.nativeReplyIpv6Extension}\n" +
                    "nativeReplyMalformedIp=${tun.nativeReplyMalformedIp}\n" +
                    "nativeReplyMalformedSample=${tun.nativeReplyMalformedSample ?: "none"}\n" +
                    "gatewayTcpAccepted=${socks.acceptedTcp}\n" +
                    "gatewayTcpBytes=${socks.forwardedTcpBytes}\n" +
                    "gatewayUdpPackets=${socks.forwardedUdpPackets}\n" +
                    "gatewayDenied=${socks.deniedConnections}\n" +
                    "tcpDestinationRejected=${socks.tcpDestinationRejected}\n" +
                    "tcpProtectionRejected=${socks.tcpProtectionRejected}\n" +
                    "tcpIoFailures=${socks.tcpIoFailures}\n" +
                    "lastTcpProtectFailure=${binder.lastTcpProtectionFailure ?: "none"}\n"
                )
            }
            runCatching { bridge.close() }
            limiter.clear()
            runCatching { gateway.close() }
            runCatching { config.delete() }
        }
    }
}
