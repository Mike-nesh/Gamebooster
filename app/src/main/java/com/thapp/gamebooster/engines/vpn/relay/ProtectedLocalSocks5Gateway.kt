package com.thapp.gamebooster.engines.vpn.relay

import com.thapp.gamebooster.BuildConfig
import com.thapp.gamebooster.core.net.DnsDomainRules
import com.thapp.gamebooster.core.net.DnsWireCodec
import android.util.Log
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Local-only, authenticated SOCKS5 gateway for a prospective native tun2socks
 * transport. Every external socket must pass the verified physical-network
 * binder BEFORE connect. Never instantiate this for a mixed app-policy TUN:
 * native tun2socks loses Android's original per-flow UID at the SOCKS layer.
 *
 * The gateway does not own a TUN, request VPN consent or enable forwarding.
 * No production session references this component until its complete policy
 * and lifecycle integration passes on devices.
 */
internal class ProtectedLocalSocks5Gateway private constructor(
    private val protectTcp: (Socket) -> Boolean,
    private val protectUdp: (DatagramSocket) -> Boolean,
    private val active: () -> Boolean,
    private val dnsRules: () -> DnsDomainRules,
    private val allowedDnsServers: () -> Set<InetAddress>,
    private val allowLoopbackForTests: Boolean,
    // SOCKS5 UDP ASSOCIATE has no binding to the authenticated TCP peer.
    // Production uses authenticated UDP-in-TCP (CMD 5) instead.
    private val permitUnboundUdpAssociate: Boolean,
) : Closeable {
    constructor(
        binder: VerifiedUnderlaySocketBinder,
        active: () -> Boolean,
        dnsRules: () -> DnsDomainRules,
        allowedDnsServers: () -> Set<InetAddress>,
    ) : this(
        binder::protectTcp, binder::protectUdp, active, dnsRules,
        allowedDnsServers, false, false,
    )

    // An isolated device test may inject loopback binders; never use this
    // constructor in VPN or release code.
    internal constructor(
        testTcpBinder: (Socket) -> Boolean,
        testUdpBinder: (DatagramSocket) -> Boolean,
        dnsRules: () -> DnsDomainRules = { DnsDomainRules() },
    ) : this(
        testTcpBinder, testUdpBinder, { true }, dnsRules,
        { emptySet() }, true, true,
    )

    data class Credentials(val username: String, val password: String)
    data class Counters(
        val acceptedTcp: Long,
        val forwardedTcpBytes: Long,
        val forwardedUdpPackets: Long,
        val blockedDns: Long,
        val deniedConnections: Long,
        val tcpDestinationRejected: Long = 0,
        val tcpProtectionRejected: Long = 0,
        val tcpIoFailures: Long = 0,
    )

    private val random = SecureRandom()
    private val listening = AtomicBoolean(false)
    private val allSockets = ConcurrentHashMap.newKeySet<Closeable>()
    private val tcpBytes = AtomicLong()
    private val tcpAccepted = AtomicLong()
    private val udpPackets = AtomicLong()
    private val denied = AtomicLong()
    private val tcpDestinationRejected = AtomicLong()
    private val tcpProtectionRejected = AtomicLong()
    private val tcpIoFailures = AtomicLong()
    private val dnsBlocked = AtomicLong()
    private val peers = ThreadPoolExecutor(
        0, MAX_CLIENTS, PEER_KEEPALIVE_SECONDS, TimeUnit.SECONDS,
        SynchronousQueue(),
        { job -> Thread(job, "gb-socks5-peer").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy(),
    )
    private var server: ServerSocket? = null
    private var acceptThread: Thread? = null
    val credentials = Credentials(token(), token())

    @Synchronized fun start(): Int {
        check(!listening.get() && !peers.isShutdown)
        val local = ServerSocket()
        local.reuseAddress = false
        local.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), LISTEN_BACKLOG)
        server = local
        listening.set(true)
        allSockets.add(local)
        acceptThread = Thread({
            while (isReady()) {
                try {
                    val client = local.accept()
                    if (!isReady() || !client.inetAddress.isLoopbackAddress) {
                        client.close()
                        continue
                    }
                    client.soTimeout = HANDSHAKE_TIMEOUT
                    allSockets.add(client)
                    try {
                        peers.execute { handlePeer(client) }
                    } catch (_: java.util.concurrent.RejectedExecutionException) {
                        denied.incrementAndGet()
                        allSockets.remove(client)
                        client.close()
                    }
                } catch (_: SocketException) {
                    break
                } catch (_: IOException) {
                    if (!isReady()) break
                }
            }
        }, "gb-socks5-loopback-accept").apply {
            isDaemon = true
            start()
        }
        return local.localPort
    }

    fun snapshot(): Counters = Counters(
        tcpAccepted.get(), tcpBytes.get(), udpPackets.get(),
        dnsBlocked.get(), denied.get(),
        tcpDestinationRejected.get(), tcpProtectionRejected.get(),
        tcpIoFailures.get(),
    )

    private fun isReady() = listening.get() && runCatching { active() }.getOrDefault(false)

    private fun handlePeer(client: Socket) {
        try {
            if (!isReady()) return
            val input = DataInputStream(client.getInputStream())
            val output = DataOutputStream(client.getOutputStream())
            if (!authenticate(input, output)) return
            if (!isReady() || input.readUnsignedByte() != SOCKS_VERSION) return
            val command = input.readUnsignedByte()
            if (input.readUnsignedByte() != 0) return
            val address = readAddress(input) ?: run {
                reply(output, SOCKS_ADDRESS_TYPE_NOT_SUPPORTED)
                return
            }
            val port = input.readUnsignedShort()
            if (!isReady()) return
            when (command) {
                1 -> tcpConnect(client, output, address, port)
                SOCKS_CMD_UDP_ASSOCIATE -> if (permitUnboundUdpAssociate)
                    udpAssociate(client, input, output, address, port)
                else reply(output, 2)
                // hev-socks5-core's FWD UDP extension: UDP datagrams framed
                // inside this already authenticated TCP connection.
                SOCKS_CMD_UDP_OVER_TCP -> udpForwardOverTcp(client, input, output, address, port)
                else -> reply(output, SOCKS_COMMAND_NOT_SUPPORTED)
            }
        } catch (_: IOException) {
            denied.incrementAndGet()
        } catch (_: InterruptedException) {
            // shutdownNow() intentionally interrupts active peer workers.
            // A normal VPN teardown must never crash the app process.
            Thread.currentThread().interrupt()
        } finally {
            allSockets.remove(client)
            runCatching { client.close() }
        }
    }

    private fun authenticate(input: DataInputStream, output: DataOutputStream): Boolean {
        if (input.readUnsignedByte() != SOCKS_VERSION) return false
        val count = input.readUnsignedByte()
        if (count !in 1..MAX_AUTH_METHODS) return false
        val methods = ByteArray(count)
        input.readFully(methods)
        if (!methods.any { it.toInt() and BYTE_MASK == 2 }) {
            output.write(byteArrayOf(SOCKS_VERSION.toByte(), NO_ACCEPTABLE_AUTH_METHOD.toByte()))
            return false
        }
        output.write(byteArrayOf(SOCKS_VERSION.toByte(), AUTH_METHOD_USERNAME_PASSWORD.toByte()))
        output.flush()
        if (input.readUnsignedByte() != 1) return false
        val userBytes = ByteArray(input.readUnsignedByte())
        input.readFully(userBytes)
        val passBytes = ByteArray(input.readUnsignedByte())
        input.readFully(passBytes)
        val userOkay = MessageDigest.isEqual(userBytes, credentials.username.toByteArray(Charsets.US_ASCII))
        val passOkay = MessageDigest.isEqual(passBytes, credentials.password.toByteArray(Charsets.US_ASCII))
        val permitted = userOkay && passOkay && isReady()
        output.write(byteArrayOf(1, if (permitted) 0 else 1))
        output.flush()
        if (!permitted) denied.incrementAndGet()
        return permitted
    }

    private fun readAddress(input: DataInputStream): InetAddress? {
        val family = input.readUnsignedByte()
        val count = when (family) {
            SOCKS_ADDRESS_TYPE_IPV4 -> IPV4_ADDRESS_BYTES
            SOCKS_ADDRESS_TYPE_IPV6 -> IPV6_ADDRESS_BYTES
            SOCKS_ADDRESS_TYPE_DOMAIN -> {
                val n = input.readUnsignedByte()
                if (n > 0) input.skipBytes(n)
                return null // No implicit DNS lookups through SOCKS.
            }
            else -> return null
        }
        val bytes = ByteArray(count)
        input.readFully(bytes)
        return InetAddress.getByAddress(bytes)
    }

    private fun allowedDestination(address: InetAddress, port: Int): Boolean {
        if (!isReady() || port !in MIN_TCP_PORT..MAX_TCP_PORT ||
            address.isAnyLocalAddress || address.isMulticastAddress ||
            address.isLinkLocalAddress) return false
        if (!allowLoopbackForTests && address.isLoopbackAddress) return false
        return address is Inet4Address || address is Inet6Address
    }

    private fun configureTcpSocket(socket: Socket) {
        runCatching { socket.tcpNoDelay = true }
        runCatching { socket.sendBufferSize = TCP_SOCKET_BUFFER_SIZE }
        runCatching { socket.receiveBufferSize = TCP_SOCKET_BUFFER_SIZE }
        socket.soTimeout = IO_TIMEOUT
    }

    private fun establishTcpRemote(
        client: Socket,
        remote: Socket,
        output: DataOutputStream,
        address: InetAddress,
        port: Int,
    ): Boolean {
        val protected = protectTcp(remote)
        if (!protected || !isReady()) {
            if (BuildConfig.DEBUG) Log.w("GbVpnGateway",
                "TCP denied: protection=" + protected + " ready=" + isReady())
            tcpProtectionRejected.incrementAndGet()
            denied.incrementAndGet()
            reply(output, 2)
            return false
        }
        configureTcpSocket(client)
        remote.connect(InetSocketAddress(address, port), CONNECT_TIMEOUT)
        client.soTimeout = IO_TIMEOUT
        remote.soTimeout = IO_TIMEOUT
        tcpAccepted.incrementAndGet()
        reply(output, 0)
        return true
    }

    private fun tcpConnect(
        client: Socket, output: DataOutputStream,
        address: InetAddress, port: Int,
    ) {
        if (!allowedDestination(address, port)) {
            if (BuildConfig.DEBUG) Log.w("GbVpnGateway", "TCP denied: destination policy")
            tcpDestinationRejected.incrementAndGet()
            denied.incrementAndGet()
            reply(output, 2)
            return
        }
        // Socket() can have no kernel FD until first bind/connect. Android 17
        // then rejects VpnService.protect(). Explicit wildcard bind creates
        // the descriptor without making a network connection. Protect and
        // bind to the verified physical Network before remote.connect().
        // A classic blocking Socket also avoids NIO IllegalBlockingModeException.
        val remote = Socket().apply {
            bind(InetSocketAddress(0))
            configureTcpSocket(this)
        }
        allSockets.add(remote)
        try {
            if (!establishTcpRemote(client, remote, output, address, port)) return
            val reverse = Thread({
                try {
                    pump(remote, client)
                } catch (_: IOException) {
                    // The peer may close independently; both ends are closed.
                } finally {
                    runCatching { client.shutdownOutput() }
                }
            }, "gb-socks5-downstream").apply {
                isDaemon = true
                start()
            }
            try {
                pump(client, remote)
            } catch (_: IOException) {
                // Expired/revoked network closes this session fail-closed.
            } finally {
                runCatching { remote.shutdownOutput() }
                try {
                    reverse.join(TCP_REVERSE_JOIN_MS)
                } catch (_: InterruptedException) {
                    // A revoked VPN may interrupt the worker while the
                    // reverse pump is still exiting. Both sockets close
                    // in the surrounding finally block.
                    Thread.currentThread().interrupt()
                }
            }
        } catch (error: IOException) {
            if (BuildConfig.DEBUG) Log.w("GbVpnGateway",
                "TCP connect/pump failed: " + error.javaClass.simpleName +
                    ": " + error.message?.take(120))
            tcpIoFailures.incrementAndGet()
            denied.incrementAndGet()
            runCatching { reply(output, SOCKS_CONNECTION_REFUSED) }
        } finally {
            allSockets.remove(remote)
            runCatching { remote.close() }
        }
    }

    private fun pump(source: Socket, destination: Socket) {
        val input = source.getInputStream()
        val output = destination.getOutputStream()
        val buffer = ByteArray(TCP_FORWARD_BUFFER_SIZE)
        while (isReady() && !source.isClosed && !destination.isClosed) {
            val n = input.read(buffer)
            if (n < 0) break
            if (n == 0) continue
            if (!isReady()) break
            output.write(buffer, 0, n)
            output.flush()
            tcpBytes.addAndGet(n.toLong())
        }
        runCatching { output.flush() }
    }

    /**
     * Extended SOCKS5 FWD UDP (CMD 5), compatible with hev-socks5-core.
     * Datagram frames travel over the authenticated TCP control stream:
     * DATLEN(2) + HDRLEN(1) + ATYP(1) + ADDRESS + PORT(2) + DATA.
     * This removes the unbound-UDP-loopback peer spoofing surface of CMD 3.
     *
     * A remote UDP socket is still protected and bound to the exact verified
     * Android underlay before connecting. No encrypted DNS interception.
     */
    private fun udpForwardOverTcp(
        client: Socket, input: DataInputStream, output: DataOutputStream,
        requestedAddress: InetAddress, requestedPort: Int,
    ) {
        if (!(requestedAddress.isAnyLocalAddress ||
                    requestedAddress.isLoopbackAddress) ||
            requestedPort != 0) {
            reply(output, 2)
            return
        }
        val relays = ConcurrentHashMap<String, DatagramSocket>()
        val dnsPending = ConcurrentHashMap<String,
            ConcurrentHashMap<Int, DnsWireCodec.Question>>()
        val startedAt = System.currentTimeMillis()
        reply(output, 0)
        client.soTimeout = IO_TIMEOUT
        try {
            while (isReady() && !client.isClosed &&
                System.currentTimeMillis() - startedAt < MAX_UDP_ASSOC_MS) {
                // A read timeout in the middle of a frame closes this session
                // instead of trying to recover at an untrusted byte boundary.
                val length = input.readUnsignedShort()
                val headerLength = input.readUnsignedByte()
                val atyp = input.readUnsignedByte()
                val addressLength = when (atyp) {
                    SOCKS_ADDRESS_TYPE_IPV4 -> IPV4_ADDRESS_BYTES
                    SOCKS_ADDRESS_TYPE_IPV6 -> IPV6_ADDRESS_BYTES
                    else -> break
                }
                if (length !in 1..MAX_TCP_UDP_PAYLOAD ||
                    headerLength != UDP_HEADER_BYTES + addressLength + PORT_BYTES) break
                val addressBytes = ByteArray(addressLength)
                input.readFully(addressBytes)
                val destinationPort = input.readUnsignedShort()
                val payload = ByteArray(length)
                input.readFully(payload)
                val address = InetAddress.getByAddress(addressBytes)
                if (!allowedDestination(address, destinationPort)) {
                    denied.incrementAndGet()
                    continue
                }
                val destination = InetSocketAddress(address, destinationPort)
                if (destinationPort == DNS_PORT) {
                    val queryBytes = ByteBuffer.wrap(payload)
                    val question = DnsWireCodec.readQuery(
                        queryBytes, 0, payload.size)
                        ?: DnsWireCodec.readQueryOpaque(
                            queryBytes, 0, payload.size)
                        ?: continue
                    val blocked = runCatching { dnsRules().denies(question.name) }
                        .getOrDefault(true)
                    if (blocked) {
                        val local = ByteBuffer.allocate(DNS_RESPONSE_BUFFER_SIZE)
                        val size = DnsWireCodec.writeNxDomain(question, local)
                        if (size > 0 && isReady()) {
                            dnsBlocked.incrementAndGet()
                            sendUdpTcpFrame(output, address, destinationPort,
                                local.array(), size)
                        }
                        continue
                    }
                    if (address !in runCatching {
                            allowedDnsServers()
                        }.getOrDefault(emptySet())) continue
                }

                val flowKey = addressBytes.joinToString(":") {
                    (it.toInt() and BYTE_MASK).toString()
                } + ":" + destinationPort
                var remote = relays[flowKey]
                if (remote == null) {
                    if (relays.size >= MAX_UDP_FLOWS) continue
                    val socket = DatagramSocket(null)
                    if (!protectUdp(socket) || !isReady()) {
                        socket.close()
                        continue
                    }
                    try {
                        socket.connect(destination)
                        socket.soTimeout = UDP_RESPONSE_TIMEOUT_MS
                    } catch (_: Exception) {
                        socket.close()
                        continue
                    }
                    relays[flowKey] = socket
                    allSockets.add(socket)
                    remote = socket
                    val target = destination
                    val key = flowKey
                    try {
                        Thread({
                            val data = ByteArray(MAX_TCP_UDP_PAYLOAD + 1)
                            val opened = System.currentTimeMillis()
                            try {
                                while (isReady() && !socket.isClosed &&
                                    !client.isClosed &&
                                    System.currentTimeMillis() - opened < MAX_UDP_FLOW_MS) {
                                    val received = DatagramPacket(data, data.size)
                                    try {
                                        socket.receive(received)
                                    } catch (_: java.net.SocketTimeoutException) {
                                        continue
                                    }
                                    if (!isReady() || received.length > MAX_TCP_UDP_PAYLOAD)
                                        continue
                                    if (target.port == DNS_PORT) {
                                        val tx = if (received.length >= 2)
                                            ((data[0].toInt() and BYTE_MASK) shl BITS_PER_BYTE) or
                                                (data[1].toInt() and BYTE_MASK)
                                        else continue
                                        val question = dnsPending[key]?.get(tx)
                                            ?: continue
                                        if (!DnsWireCodec.matchesReply(question,
                                                ByteBuffer.wrap(data), 0,
                                                received.length)) continue
                                        dnsPending[key]?.remove(tx, question)
                                    }
                                    sendUdpTcpFrame(output, target.address,
                                        target.port, data, received.length)
                                    udpPackets.incrementAndGet()
                                }
                            } catch (_: IOException) {
                                // Remote or client was closed/revoked.
                            } finally {
                                relays.remove(key, socket)
                                dnsPending.remove(key)
                                allSockets.remove(socket)
                                socket.close()
                            }
                        }, "gb-socks5-udp-tcp-reply").apply {
                            isDaemon = true
                            start()
                        }
                    } catch (_: RuntimeException) {
                        relays.remove(key, socket)
                        allSockets.remove(socket)
                        socket.close()
                        continue
                    }
                }
                try {
                    if (destinationPort == DNS_PORT) {
                        val query = ByteBuffer.wrap(payload)
                        val parsed = DnsWireCodec.readQuery(query, 0, payload.size)
                            ?: DnsWireCodec.readQueryOpaque(query, 0, payload.size)
                            ?: continue
                        val pending = dnsPending.getOrPut(flowKey) {
                            ConcurrentHashMap()
                        }
                        if (pending.size >= MAX_PENDING_DNS_QUERIES) pending.clear()
                        pending[parsed.transactionId] = parsed
                    }
                    if (!isReady()) break
                    remote.send(DatagramPacket(payload, payload.size))
                    udpPackets.incrementAndGet()
                } catch (_: IOException) {
                    relays.remove(flowKey, remote)
                    allSockets.remove(remote)
                    remote.close()
                }
            }
        } catch (_: IOException) {
            // Truncated frame, idle timeout, or closed control connection.
        } finally {
            for (socket in relays.values) {
                allSockets.remove(socket)
                runCatching { socket.close() }
            }
            relays.clear()
            dnsPending.clear()
        }
    }

    private fun sendUdpTcpFrame(
        output: DataOutputStream,
        address: InetAddress,
        port: Int,
        payload: ByteArray,
        length: Int,
    ) {
        if (length !in 1..MAX_TCP_UDP_PAYLOAD || !isReady()) return
        val bytes = address.address
        if (bytes.size != IPV4_ADDRESS_BYTES && bytes.size != IPV6_ADDRESS_BYTES) return
        synchronized(output) {
            if (!isReady()) return
            output.writeShort(length)
            output.writeByte(UDP_HEADER_BYTES + bytes.size + PORT_BYTES)
            output.writeByte(if (bytes.size == IPV4_ADDRESS_BYTES) SOCKS_ADDRESS_TYPE_IPV4 else SOCKS_ADDRESS_TYPE_IPV6)
            output.write(bytes)
            output.writeShort(port)
            output.write(payload, 0, length)
            output.flush()
        }
    }

    private fun udpAssociate(
        client: Socket, input: DataInputStream, output: DataOutputStream,
        requestedAddress: InetAddress, requestedPort: Int,
    ) {
        // Native SOCKS5 asks for 0.0.0.0:0; never accept a foreign
        // UDP bind address. The gateway itself only accepts localhost.
        if (!(requestedAddress.isAnyLocalAddress || requestedAddress.isLoopbackAddress) ||
            requestedPort != 0) {
            reply(output, 2)
            return
        }
        val listener = DatagramSocket(null)
        listener.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
        listener.soTimeout = UDP_LISTENER_TIMEOUT_MILLIS
        allSockets.add(listener)
        val relays = ConcurrentHashMap<String, DatagramSocket>()
        val dnsPending = ConcurrentHashMap<String,
            ConcurrentHashMap<Int, DnsWireCodec.Question>>()
        val udpWorker = Thread({
            val packetBuffer = ByteArray(UDP_FORWARD_BUFFER_SIZE)
            var peer: InetSocketAddress? = null
            val startedAt = System.currentTimeMillis()
            try {
                while (isReady() && !listener.isClosed &&
                    System.currentTimeMillis() - startedAt < MAX_UDP_ASSOC_MS) {
                    val inputPacket = DatagramPacket(packetBuffer, packetBuffer.size)
                    try {
                        listener.receive(inputPacket)
                    } catch (_: java.net.SocketTimeoutException) {
                        continue
                    }
                    val sender = inputPacket.socketAddress as? InetSocketAddress ?: continue
                    if (!sender.address.isLoopbackAddress) continue
                    if (peer == null) peer = sender
                    if (peer != sender) continue
                    val decoded = decodeUdp(inputPacket.data, inputPacket.length) ?: continue
                    if (!allowedDestination(decoded.address, decoded.port)) continue
                    if (decoded.port == DNS_PORT && processLocalDns(
                            listener, sender, decoded)) continue
                    // DNS forwarding must use ONLY DNS servers advertised
                    // by the physical network; no hardcoded resolver.
                    val question = if (decoded.port == DNS_PORT) {
                        val bytes = ByteBuffer.wrap(decoded.payload)
                        (DnsWireCodec.readQuery(bytes, 0, bytes.remaining())
                            ?: DnsWireCodec.readQueryOpaque(
                                bytes, 0, bytes.remaining())) ?: continue
                    } else null
                    if (question != null &&
                        decoded.address !in runCatching {
                            allowedDnsServers()
                        }.getOrDefault(emptySet())) continue
                    val destination = InetSocketAddress(decoded.address, decoded.port)
                    val flowKey = decoded.address.address.joinToString(":") {
                        (it.toInt() and BYTE_MASK).toString()
                    } + ":" + decoded.port
                    var remote = relays[flowKey]
                    if (remote == null) {
                        if (relays.size >= MAX_UDP_FLOWS) continue
                        val fresh = DatagramSocket(null)
                        if (!protectUdp(fresh) || !isReady()) {
                            fresh.close()
                            continue
                        }
                        try {
                            fresh.connect(destination)
                            fresh.soTimeout = UDP_RESPONSE_TIMEOUT_MS
                        } catch (_: Exception) {
                            fresh.close()
                            continue
                        }
                        allSockets.add(fresh)
                        relays[flowKey] = fresh
                        remote = fresh
                        val fromNative = sender
                        val target = destination
                        Thread({
                            val buffer = ByteArray(UDP_FORWARD_BUFFER_SIZE)
                            val openedAt = System.currentTimeMillis()
                            try {
                                while (isReady() && !fresh.isClosed &&
                                    System.currentTimeMillis() - openedAt < MAX_UDP_FLOW_MS) {
                                    val response = DatagramPacket(buffer, buffer.size)
                                    try {
                                        fresh.receive(response)
                                    } catch (_: java.net.SocketTimeoutException) {
                                        continue
                                    }
                                    if (!isReady()) break
                                    if (target.port == DNS_PORT) {
                                        // Match ID, QNAME, TYPE and flags before
                                        // accepting a DNS response as trusted.
                                        val tx = if (response.length >= 2)
                                            ((buffer[0].toInt() and BYTE_MASK) shl BITS_PER_BYTE) or
                                                (buffer[1].toInt() and BYTE_MASK)
                                        else continue
                                        val original = dnsPending[flowKey]?.get(tx)
                                            ?: continue
                                        if (!DnsWireCodec.matchesReply(
                                                original, ByteBuffer.wrap(buffer),
                                                0, response.length)) continue
                                        dnsPending[flowKey]?.remove(tx, original)
                                    }
                                    val encoded = encodeUdp(target.address, target.port,
                                        response.data, response.length)
                                    if (encoded.isNotEmpty()) {
                                        // Android 11 synchronizes receive() on the socket monitor.
                                        // Holding that same monitor for send() can starve replies
                                        // while the listener waits for another incoming packet.
                                        listener.send(DatagramPacket(encoded, encoded.size, fromNative))
                                        udpPackets.incrementAndGet()
                                    }
                                }
                            } catch (_: IOException) {
                                // Closed/revoked network.
                            } finally {
                                relays.remove(flowKey, fresh)
                                dnsPending.remove(flowKey)
                                allSockets.remove(fresh)
                                fresh.close()
                            }
                        }, "gb-socks5-udp-reply").apply { isDaemon = true; start() }
                    }
                    try {
                        if (question != null) {
                            val outstanding = dnsPending.getOrPut(flowKey) {
                                ConcurrentHashMap()
                            }
                            if (outstanding.size >= MAX_PENDING_DNS_QUERIES) outstanding.clear()
                            outstanding[question.transactionId] = question
                        }
                        remote.send(DatagramPacket(decoded.payload, decoded.payload.size))
                        udpPackets.incrementAndGet()
                    } catch (_: IOException) {
                        relays.remove(flowKey, remote)
                        allSockets.remove(remote)
                        remote.close()
                    }
                }
            } catch (_: IOException) {
                // Session closed, network revoked, or UDP listener failed.
            } finally {
                for (socket in relays.values) {
                    allSockets.remove(socket)
                    socket.close()
                }
                relays.clear()
                dnsPending.clear()
                allSockets.remove(listener)
                listener.close()
            }
        }, "gb-socks5-udp-assoc").apply { isDaemon = true }
        try {
            reply(output, 0, listener.localPort)
            udpWorker.start()
            client.soTimeout = CLIENT_TIMEOUT_MS
            val startedAt = System.currentTimeMillis()
            while (isReady() && !listener.isClosed &&
                System.currentTimeMillis() - startedAt < MAX_UDP_ASSOC_MS) {
                try {
                    if (input.read() < 0) break
                } catch (_: java.net.SocketTimeoutException) {
                    // Re-check active epoch and client lifecycle.
                }
            }
        } catch (_: IOException) {
            // Closing the TCP control socket invalidates UDP association.
        } finally {
            allSockets.remove(listener)
            listener.close()
            runCatching { udpWorker.join(UDP_WORKER_JOIN_MS) }
        }
    }

    private data class UdpMessage(
        val address: InetAddress,
        val port: Int,
        val payload: ByteArray,
    )

    private fun decodeUdp(data: ByteArray, length: Int): UdpMessage? {
        if (length !in MIN_UDP_HEADER_BYTES..MAX_TCP_UDP_PAYLOAD || data[0] != 0.toByte() ||
            data[1] != 0.toByte() || data[2] != 0.toByte()) return null
        val size = when (data[UDP_ADDRESS_TYPE_INDEX].toInt() and BYTE_MASK) {
            SOCKS_ADDRESS_TYPE_IPV4 -> IPV4_ADDRESS_BYTES
            SOCKS_ADDRESS_TYPE_IPV6 -> IPV6_ADDRESS_BYTES
            else -> return null // No DNS resolution of SOCKS hostnames.
        }
        val header = UDP_HEADER_BYTES + size + PORT_BYTES
        if (length < header || length == header) return null
        val address = InetAddress.getByAddress(data.copyOfRange(UDP_HEADER_BYTES, UDP_HEADER_BYTES + size))
        val port = (data[UDP_HEADER_BYTES + size].toInt() and BYTE_MASK shl BITS_PER_BYTE) or
            (data[UDP_HEADER_BYTES + 1 + size].toInt() and BYTE_MASK)
        if (port == 0) return null
        return UdpMessage(address, port, data.copyOfRange(header, length))
    }

    private fun encodeUdp(
        address: InetAddress, port: Int,
        payload: ByteArray, length: Int,
    ): ByteArray {
        if (length !in 1..MAX_TCP_UDP_PAYLOAD) return byteArrayOf()
        val ip = address.address
        val result = ByteArray(UDP_HEADER_BYTES + ip.size + PORT_BYTES + length)
        result[UDP_ADDRESS_TYPE_INDEX] =
            (if (ip.size == IPV6_ADDRESS_BYTES) SOCKS_ADDRESS_TYPE_IPV6 else SOCKS_ADDRESS_TYPE_IPV4).toByte()
        ip.copyInto(result, UDP_HEADER_BYTES)
        result[UDP_HEADER_BYTES + ip.size] = (port ushr BITS_PER_BYTE).toByte()
        result[UDP_HEADER_BYTES + 1 + ip.size] = port.toByte()
        payload.copyInto(result, UDP_HEADER_BYTES + PORT_BYTES + ip.size, 0, length)
        return result
    }

    /** RFC1035 answers for blocked DNS domains, with no upstream socket. */
    private fun processLocalDns(
        listener: DatagramSocket,
        peer: InetSocketAddress,
        message: UdpMessage,
    ): Boolean {
        val bytes = ByteBuffer.wrap(message.payload)
        val parsed = DnsWireCodec.readQuery(bytes, 0, bytes.remaining())
            ?: DnsWireCodec.readQueryOpaque(bytes, 0, bytes.remaining())
            ?: return true // Reject malformed DNS without forwarding.
        val rules = runCatching { dnsRules() }.getOrElse { return true }
        if (!rules.denies(parsed.name)) return false
        val reply = ByteBuffer.allocate(DNS_RESPONSE_BUFFER_SIZE)
        val size = DnsWireCodec.writeNxDomain(parsed, reply)
        if (size > 0) {
            val encoded = encodeUdp(message.address, message.port,
                reply.array(), size)
            if (encoded.isNotEmpty() && isReady()) {
                // Do not contend with the listener's blocking receive() monitor.
                dnsBlocked.incrementAndGet()
                listener.send(DatagramPacket(encoded, encoded.size, peer))
            }
        }
        return true
    }

    private fun reply(output: DataOutputStream, code: Int, port: Int = 0) {
        output.write(byteArrayOf(
            SOCKS_VERSION.toByte(), code.toByte(), 0, SOCKS_ADDRESS_TYPE_IPV4.toByte(), 127, 0, 0, 1,
            (port ushr BITS_PER_BYTE).toByte(), port.toByte(),
        ))
        output.flush()
    }

    private fun token(): String {
        val raw = ByteArray(TOKEN_BYTES)
        random.nextBytes(raw)
        return raw.joinToString("") { "%02x".format(it.toInt() and BYTE_MASK) }
    }

    override fun close() {
        if (!listening.getAndSet(false)) return
        for (socket in allSockets) runCatching { socket.close() }
        allSockets.clear()
        peers.shutdownNow()
        runCatching { acceptThread?.join(ACCEPT_JOIN_MS) }
    }

    private companion object {
        // RFC 1928 SOCKS5 wire vocabulary. Keep command and address codes distinct.
        const val SOCKS_VERSION = 5
        const val SOCKS_CMD_UDP_ASSOCIATE = 3
        const val SOCKS_CMD_UDP_OVER_TCP = 5
        const val SOCKS_COMMAND_NOT_SUPPORTED = 7
        const val SOCKS_ADDRESS_TYPE_NOT_SUPPORTED = 8
        const val SOCKS_CONNECTION_REFUSED = 5
        const val SOCKS_ADDRESS_TYPE_IPV4 = 1
        const val SOCKS_ADDRESS_TYPE_DOMAIN = 3
        const val SOCKS_ADDRESS_TYPE_IPV6 = 4
        const val IPV4_ADDRESS_BYTES = 4
        const val IPV6_ADDRESS_BYTES = 16
        const val MAX_AUTH_METHODS = 16
        const val NO_ACCEPTABLE_AUTH_METHOD = -1
        const val AUTH_METHOD_USERNAME_PASSWORD = 2
        const val UDP_HEADER_BYTES = 4
        const val PORT_BYTES = 2
        const val UDP_ADDRESS_TYPE_INDEX = 3
        const val MIN_UDP_HEADER_BYTES = 10
        const val UDP_LISTENER_TIMEOUT_MILLIS = 350
        const val LISTEN_BACKLOG = 16


        // RFC 1928 framing and DNS transport limits; never change wire bytes.
        const val BYTE_MASK = 0xFF
        const val BITS_PER_BYTE = 8
        const val DNS_PORT = 53
        const val MIN_TCP_PORT = 1
        const val MAX_TCP_PORT = 65535
        const val TCP_FORWARD_BUFFER_SIZE = 8192
        const val TCP_SOCKET_BUFFER_SIZE = 524288
        const val UDP_FORWARD_BUFFER_SIZE = 2048
        const val DNS_RESPONSE_BUFFER_SIZE = 1232
        const val UDP_RESPONSE_TIMEOUT_MS = 600
        const val MAX_PENDING_DNS_QUERIES = 32
        const val TOKEN_BYTES = 24
        const val PEER_KEEPALIVE_SECONDS = 30L
        const val CLIENT_TIMEOUT_MS = 1000
        const val UDP_ASSOCIATE_JOIN_MS = 1500L
        const val TCP_REVERSE_JOIN_MS = 30_000L
        const val UDP_WORKER_JOIN_MS = 1200L
        const val ACCEPT_JOIN_MS = 800L

        const val MAX_CLIENTS = 16
        const val MAX_UDP_FLOWS = 24
        const val MAX_TCP_UDP_PAYLOAD = 1500
        const val CONNECT_TIMEOUT = 8000
        const val HANDSHAKE_TIMEOUT = 6000
        const val IO_TIMEOUT = 120000
        const val MAX_UDP_ASSOC_MS = 180_000L
        const val MAX_UDP_FLOW_MS = 60_000L
    }
}
