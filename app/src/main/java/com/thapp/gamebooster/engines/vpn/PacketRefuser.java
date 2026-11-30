package com.thapp.gamebooster.engines.vpn;

/**
 * Construye respuestas de rechazo inmediato para los paquetes que entran al túnel "sumidero".
 *
 * Sin esto, una app bloqueada espera el timeout completo (decenas de segundos) y reintenta, gastando
 * batería. Con un RST (TCP) o un ICMP "puerto inalcanzable" (UDP) la app falla al instante, igual que
 * con una conexión rechazada. Código puro Java, sin dependencias de Android, para poder probarlo en JVM.
 *
 * Devuelve null cuando el paquete debe simplemente descartarse (no es SYN/UDP, está truncado,
 * es fragmento, multicast/broadcast, etc.).
 */
public final class PacketRefuser {
    private PacketRefuser() {}

    private static final int TCP_PROTO = 6;
    private static final int UDP_PROTO = 17;
    private static final int ICMP_PROTO = 1;
    private static final int ICMPV6_PROTO = 58;

    public static byte[] refusal(byte[] p, int length) {
        if (p == null || length < 1 || length > p.length) return null;
        int version = (p[0] >> 4) & 0x0F;
        if (version == 4) return refuseV4(p, length);
        if (version == 6) return refuseV6(p, length);
        return null;
    }

    /**
     * Allocation-free TUN reply encoder. Reads the entire packet from a
     * reusable direct ByteBuffer and emits an immediate TCP RST or ICMP
     * port-unreachable into another reusable buffer.
     *
     * Returns the reply length, or 0 for unsupported/malformed packets.
     * Does not mutate inbound bytes or create Java heap arrays.
     */
    public static int refusal(java.nio.ByteBuffer in, int length,
                              java.nio.ByteBuffer out) {
        if (in == null || out == null || in == out || out.isReadOnly() ||
            length < 1 || length > in.limit()) return 0;
        // Encoders use absolute puts; a reused buffer may have a short limit.
        out.clear();
        final int version = (in.get(0) & 0xFF) >>> 4;
        if (version == 4) return refuseDirectV4(in, length, out);
        if (version == 6) return refuseDirectV6(in, length, out);
        return 0;
    }

    private static int refuseDirectV4(
        java.nio.ByteBuffer in, int length, java.nio.ByteBuffer out) {
        if (length < 20) return 0;
        final int ihl = (in.get(0) & 15) * 4;
        if (ihl < 20 || length < ihl) return 0;
        final int total = read16(in, 2);
        if (total < ihl || total > length ||
            (read16(in, 6) & 0x3FFF) != 0 ||
            (in.get(16) & 0xFF) >= 224) return 0;
        final int proto = in.get(9) & 0xFF;

        if (proto == TCP_PROTO) {
            if (total < ihl + 20 || !isPlainSyn(in.get(ihl + 13)) ||
                out.capacity() < 40) return 0;
            final int tcpHeader = (in.get(ihl + 12) >>> 4) & 15;
            if (tcpHeader < 5 || total < ihl + tcpHeader * 4) return 0;
            writeIpv4Header(out, in, 40, TCP_PROTO);
            writeTcpReset(out, 20, in, ihl);
            final long pseudo = checksumSum(out, 12, 8, 0) + TCP_PROTO + 20;
            write16(out, 36, checksumFold(
                checksumSum(out, 20, 20, pseudo)));
            return 40;
        }
        if (proto == UDP_PROTO) {
            if (total < ihl + 8) return 0;
            final int dns = dnsNxdomainV4(in, ihl, total, out);
            if (dns > 0) return dns;
            final int quote = ihl + 8;
            final int replySize = 20 + 8 + quote;
            if (out.capacity() < replySize) return 0;
            writeIpv4Header(out, in, replySize, ICMP_PROTO);
            out.put(20, (byte) 3);
            out.put(21, (byte) 3);
            write16(out, 22, 0);
            write32(out, 24, 0);
            for (int i = 0; i < quote; i++) {
                out.put(28 + i, in.get(i));
            }
            write16(out, 22, checksumFold(
                checksumSum(out, 20, 8 + quote, 0)));
            return replySize;
        }
        return 0;
    }

    private static int refuseDirectV6(
        java.nio.ByteBuffer in, int length, java.nio.ByteBuffer out) {
        if (length < 40) return 0;
        final int payload = read16(in, 4);
        if (40 + payload > length || (in.get(24) & 0xFF) == 0xFF)
            return 0;
        // IPv6 extensions and fragments are not interpreted. The TUN
        // remains a sinkhole: unsupported packets cannot bypass filtering.
        final int proto = in.get(6) & 0xFF;

        if (proto == TCP_PROTO) {
            if (payload < 20 || !isPlainSyn(in.get(53)) ||
                out.capacity() < 60) return 0;
            final int headerWords = (in.get(52) >>> 4) & 15;
            if (headerWords < 5 || payload < headerWords * 4) return 0;
            writeIpv6Header(out, in, 20, TCP_PROTO);
            writeTcpReset(out, 40, in, 40);
            final long pseudo = checksumSum(out, 8, 32, 0) +
                20 + TCP_PROTO;
            write16(out, 56, checksumFold(
                checksumSum(out, 40, 20, pseudo)));
            return 60;
        }
        if (proto == UDP_PROTO) {
            if (payload < 8) return 0;
            final int dns = dnsNxdomainV6(in, payload, out);
            if (dns > 0) return dns;
            final int quote = Math.min(40 + payload, 1232);
            final int icmpLen = 8 + quote;
            if (out.capacity() < 40 + icmpLen) return 0;
            writeIpv6Header(out, in, icmpLen, ICMPV6_PROTO);
            out.put(40, (byte) 1);
            out.put(41, (byte) 4);
            write16(out, 42, 0);
            write32(out, 44, 0);
            for (int i = 0; i < quote; i++) {
                out.put(48 + i, in.get(i));
            }
            final long pseudo = checksumSum(out, 8, 32, 0) +
                icmpLen + ICMPV6_PROTO;
            write16(out, 42, checksumFold(
                checksumSum(out, 40, icmpLen, pseudo)));
            return 40 + icmpLen;
        }
        return 0;
    }

    /**
     * RFC 1035 NXDOMAIN, not a synthetic 0.0.0.0 A record. The original
     * DNS question is echoed with no answers, zero authority/additionals.
     * We never forward DNS for apps that are explicitly BLOCKed.
     */
    private static int dnsQuestionLength(
        java.nio.ByteBuffer input, int dnsAt, int dnsBytes) {
        if (dnsBytes < 17 || dnsBytes > 1400) return -1;
        final int flags = read16(input, dnsAt + 2);
        if ((flags & 0xF800) != 0 || read16(input, dnsAt + 4) != 1)
            return -1;
        int cursor = dnsAt + 12;
        final int limit = dnsAt + dnsBytes;
        while (cursor < limit) {
            final int len = input.get(cursor++) & 0xFF;
            if ((len & 0xC0) != 0) return -1; // no compressed QNAMEs
            if (len == 0) {
                if (cursor + 4 > limit) return -1;
                return cursor + 4 - dnsAt;
            }
            if (len > 63 || cursor + len > limit ||
                cursor - dnsAt > 255) return -1;
            cursor += len;
        }
        return -1;
    }

    private static void writeDnsAnswer(
        java.nio.ByteBuffer in, int dnsAt, int questionBytes,
        java.nio.ByteBuffer out, int answerAt) {
        // DNS transaction id and QNAME/QTYPE/QCLASS unchanged.
        out.put(answerAt, in.get(dnsAt));
        out.put(answerAt + 1, in.get(dnsAt + 1));
        out.put(answerAt + 2,
            (byte) (0x80 | (in.get(dnsAt + 2) & 1))); // QR, copy RD
        out.put(answerAt + 3, (byte) 3); // RCODE 3: NXDOMAIN
        write16(out, answerAt + 4, 1);   // QDCOUNT
        write16(out, answerAt + 6, 0);   // ANCOUNT
        write16(out, answerAt + 8, 0);   // NSCOUNT
        write16(out, answerAt + 10, 0);  // ARCOUNT
        for (int j = 12; j < questionBytes; j++) {
            out.put(answerAt + j, in.get(dnsAt + j));
        }
    }

    private static int dnsNxdomainV4(
        java.nio.ByteBuffer in, int ihl, int total,
        java.nio.ByteBuffer out) {
        if (read16(in, ihl + 2) != 53 || total < ihl + 8 + 17)
            return 0;
        final int udpLen = read16(in, ihl + 4);
        if (udpLen < 8 + 17 || udpLen > total - ihl) return 0;
        final int dnsAt = ihl + 8;
        final int questionLen = dnsQuestionLength(in, dnsAt, udpLen - 8);
        if (questionLen < 0) return 0;
        final int replyUdpLen = 8 + questionLen;
        final int replyLen = 20 + replyUdpLen;
        if (replyLen > out.capacity()) return 0;

        writeIpv4Header(out, in, replyLen, UDP_PROTO);
        write16(out, 20, 53);
        write16(out, 22, read16(in, ihl));
        write16(out, 24, replyUdpLen);
        write16(out, 26, 0);
        writeDnsAnswer(in, dnsAt, questionLen, out, 28);
        long pseudo = checksumSum(out, 12, 8, 0) + UDP_PROTO + replyUdpLen;
        int checksum = checksumFold(checksumSum(out, 20, replyUdpLen, pseudo));
        write16(out, 26, checksum == 0 ? 0xFFFF : checksum);
        return replyLen;
    }

    private static int dnsNxdomainV6(
        java.nio.ByteBuffer in, int payload, java.nio.ByteBuffer out) {
        if (read16(in, 42) != 53 || payload < 8 + 17)
            return 0;
        final int udpLen = read16(in, 44);
        if (udpLen < 8 + 17 || udpLen > payload) return 0;
        final int questionLen = dnsQuestionLength(in, 48, udpLen - 8);
        if (questionLen < 0) return 0;
        final int replyUdpLen = 8 + questionLen;
        final int replyLen = 40 + replyUdpLen;
        if (replyLen > out.capacity()) return 0;

        writeIpv6Header(out, in, replyUdpLen, UDP_PROTO);
        write16(out, 40, 53);
        write16(out, 42, read16(in, 40));
        write16(out, 44, replyUdpLen);
        write16(out, 46, 0);
        writeDnsAnswer(in, 48, questionLen, out, 48);
        long pseudo = checksumSum(out, 8, 32, 0) +
            replyUdpLen + UDP_PROTO;
        int checksum = checksumFold(checksumSum(out, 40, replyUdpLen, pseudo));
        write16(out, 46, checksum == 0 ? 0xFFFF : checksum);
        return replyLen;
    }

    private static void writeIpv4Header(
        java.nio.ByteBuffer out, java.nio.ByteBuffer in, int len, int proto) {
        out.put(0, (byte) 0x45);
        out.put(1, (byte) 0);
        write16(out, 2, len);
        write16(out, 4, 0);
        write16(out, 6, 0x4000);
        out.put(8, (byte) 64);
        out.put(9, (byte) proto);
        write16(out, 10, 0);
        for (int i = 0; i < 4; i++) {
            out.put(12 + i, in.get(16 + i));
            out.put(16 + i, in.get(12 + i));
        }
        write16(out, 10, checksumFold(checksumSum(out, 0, 20, 0)));
    }

    private static void writeIpv6Header(
        java.nio.ByteBuffer out, java.nio.ByteBuffer in, int payload, int next) {
        out.put(0, (byte) 0x60);
        out.put(1, (byte) 0);
        out.put(2, (byte) 0);
        out.put(3, (byte) 0);
        write16(out, 4, payload);
        out.put(6, (byte) next);
        out.put(7, (byte) 64);
        for (int i = 0; i < 16; i++) {
            out.put(8 + i, in.get(24 + i));
            out.put(24 + i, in.get(8 + i));
        }
    }

    private static void writeTcpReset(
        java.nio.ByteBuffer out, int at,
        java.nio.ByteBuffer in, int inAt) {
        write16(out, at, read16(in, inAt + 2));
        write16(out, at + 2, read16(in, inAt));
        write32(out, at + 4, 0);
        final long seq = ((long) (in.get(inAt + 4) & 0xFF) << 24) |
            ((long) (in.get(inAt + 5) & 0xFF) << 16) |
            ((long) (in.get(inAt + 6) & 0xFF) << 8) |
            (in.get(inAt + 7) & 0xFF);
        write32(out, at + 8, (seq + 1) & 0xFFFFFFFFL);
        out.put(at + 12, (byte) 0x50);
        out.put(at + 13, (byte) 0x14);
        write16(out, at + 14, 0);
        write16(out, at + 16, 0);
        write16(out, at + 18, 0);
    }

    private static int read16(java.nio.ByteBuffer b, int offset) {
        return ((b.get(offset) & 0xFF) << 8) |
            (b.get(offset + 1) & 0xFF);
    }

    private static void write16(java.nio.ByteBuffer b, int o, int v) {
        b.put(o, (byte) (v >>> 8));
        b.put(o + 1, (byte) v);
    }

    private static void write32(java.nio.ByteBuffer b, int o, long v) {
        b.put(o, (byte) (v >>> 24));
        b.put(o + 1, (byte) (v >>> 16));
        b.put(o + 2, (byte) (v >>> 8));
        b.put(o + 3, (byte) v);
    }

    private static long checksumSum(
        java.nio.ByteBuffer b, int at, int count, long sum) {
        int i = at;
        final int end = at + count;
        while (i + 1 < end) {
            sum += ((b.get(i) & 0xFF) << 8) | (b.get(i + 1) & 0xFF);
            i += 2;
        }
        if (i < end) sum += (b.get(i) & 0xFF) << 8;
        return sum;
    }

    private static int checksumFold(long sum) {
        while ((sum >>> 16) != 0) sum = (sum & 0xFFFF) + (sum >>> 16);
        return (int) (~sum & 0xFFFF);
    }

    // ---------------------------------------------------------------- IPv4

    private static byte[] refuseV4(byte[] p, int length) {
        if (length < 20) return null;
        int ihl = (p[0] & 0x0F) * 4;
        if (ihl < 20 || length < ihl) return null;
        int total = u16(p, 2);
        if (total < ihl || total > length) return null;
        if ((u16(p, 6) & 0x3FFF) != 0) return null;          // MF o offset: no responder a fragmentos
        if ((p[16] & 0xFF) >= 224) return null;               // multicast / broadcast
        int proto = p[9] & 0xFF;

        if (proto == TCP_PROTO) {
            if (total < ihl + 20 || !isPlainSyn(p[ihl + 13])) return null;
            byte[] out = new byte[40];
            ipv4Header(out, 40, TCP_PROTO, p);
            tcpReset(out, 20, p, ihl);
            long s = sum(out, 12, 8, 0) + TCP_PROTO + 20;
            put16(out, 20 + 16, fold(sum(out, 20, 20, s)));
            return out;
        }
        if (proto == UDP_PROTO) {
            if (total < ihl + 8) return null;
            int quoted = ihl + 8;
            byte[] out = new byte[20 + 8 + quoted];
            ipv4Header(out, out.length, ICMP_PROTO, p);
            out[20] = 3;                                      // destination unreachable
            out[21] = 3;                                      // port unreachable
            System.arraycopy(p, 0, out, 28, quoted);
            put16(out, 22, fold(sum(out, 20, out.length - 20, 0)));
            return out;
        }
        return null;
    }

    /** Cabecera IPv4 de 20 bytes con origen/destino invertidos respecto a {@code in}. */
    private static void ipv4Header(byte[] out, int total, int proto, byte[] in) {
        out[0] = 0x45;
        put16(out, 2, total);
        put16(out, 6, 0x4000);                                // DF
        out[8] = 64;
        out[9] = (byte) proto;
        System.arraycopy(in, 16, out, 12, 4);                 // origen = destino original
        System.arraycopy(in, 12, out, 16, 4);                 // destino = origen original
        put16(out, 10, fold(sum(out, 0, 20, 0)));
    }

    // ---------------------------------------------------------------- IPv6

    private static byte[] refuseV6(byte[] p, int length) {
        if (length < 40) return null;
        int payload = u16(p, 4);
        if (40 + payload > length) return null;
        if ((p[24] & 0xFF) == 0xFF) return null;              // destino multicast
        int next = p[6] & 0xFF;

        if (next == TCP_PROTO) {
            if (payload < 20 || !isPlainSyn(p[40 + 13])) return null;
            byte[] out = new byte[60];
            ipv6Header(out, 20, TCP_PROTO, p);
            tcpReset(out, 40, p, 40);
            long s = sum(out, 8, 32, 0) + 20 + TCP_PROTO;
            put16(out, 40 + 16, fold(sum(out, 40, 20, s)));
            return out;
        }
        if (next == UDP_PROTO) {
            if (payload < 8) return null;
            int quoted = Math.min(40 + payload, 1232);
            int icmpLen = 8 + quoted;
            byte[] out = new byte[40 + icmpLen];
            ipv6Header(out, icmpLen, ICMPV6_PROTO, p);
            out[40] = 1;                                      // destination unreachable
            out[41] = 4;                                      // port unreachable
            System.arraycopy(p, 0, out, 48, quoted);
            long s = sum(out, 8, 32, 0) + icmpLen + ICMPV6_PROTO;
            put16(out, 42, fold(sum(out, 40, icmpLen, s)));
            return out;
        }
        return null;
    }

    private static void ipv6Header(byte[] out, int payloadLen, int next, byte[] in) {
        out[0] = 0x60;
        put16(out, 4, payloadLen);
        out[6] = (byte) next;
        out[7] = 64;
        System.arraycopy(in, 24, out, 8, 16);                 // origen = destino original
        System.arraycopy(in, 8, out, 24, 16);                 // destino = origen original
    }

    // ---------------------------------------------------------------- TCP

    private static boolean isPlainSyn(byte flags) {
        int f = flags & 0xFF;
        return (f & 0x02) != 0 && (f & 0x10) == 0 && (f & 0x04) == 0;
    }

    /** Escribe un segmento RST+ACK de 20 bytes en out[at..] respondiendo al SYN en in[inAt..]. */
    private static void tcpReset(byte[] out, int at, byte[] in, int inAt) {
        out[at] = in[inAt + 2];
        out[at + 1] = in[inAt + 3];
        out[at + 2] = in[inAt];
        out[at + 3] = in[inAt + 1];
        long seq = u32(in, inAt + 4);
        put32(out, at + 8, (seq + 1) & 0xFFFFFFFFL);          // ack = seq + 1
        out[at + 12] = 0x50;                                  // 5 palabras de cabecera
        out[at + 13] = 0x14;                                  // RST | ACK
    }

    // ---------------------------------------------------------------- utilidades

    private static int u16(byte[] b, int o) { return ((b[o] & 0xFF) << 8) | (b[o + 1] & 0xFF); }

    private static long u32(byte[] b, int o) {
        return ((long) (b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }

    private static void put16(byte[] b, int o, int v) { b[o] = (byte) (v >> 8); b[o + 1] = (byte) v; }

    private static void put32(byte[] b, int o, long v) {
        b[o] = (byte) (v >> 24); b[o + 1] = (byte) (v >> 16); b[o + 2] = (byte) (v >> 8); b[o + 3] = (byte) v;
    }

    private static long sum(byte[] d, int off, int len, long s) {
        int i = off, end = off + len;
        while (i + 1 < end) { s += ((d[i] & 0xFF) << 8) | (d[i + 1] & 0xFF); i += 2; }
        if (i < end) s += (d[i] & 0xFF) << 8;
        return s;
    }

    private static int fold(long s) {
        while ((s >> 16) != 0) s = (s & 0xFFFF) + (s >> 16);
        return (int) (~s & 0xFFFF);
    }
}
