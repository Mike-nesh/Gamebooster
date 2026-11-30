package com.thapp.gamebooster.engines.vpn;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class PacketRefuserTest {
    private static final byte[] SRC4 = {10, (byte) 215, (byte) 173, 1};
    private static final byte[] DST4 = {(byte) 142, (byte) 250, 1, 1};

    private static byte[] tcp4(int flags) {
        byte[] p = new byte[40];
        p[0] = 0x45; p[2] = 0; p[3] = 40; p[8] = 64; p[9] = 6;
        System.arraycopy(SRC4, 0, p, 12, 4);
        System.arraycopy(DST4, 0, p, 16, 4);
        p[20] = (byte) 0xC3; p[21] = 0x50;      // puerto origen 50000
        p[22] = 0x01; p[23] = (byte) 0xBB;      // puerto destino 443
        p[24] = 0x00; p[25] = 0x00; p[26] = 0x10; p[27] = 0x00; // seq 4096
        p[32] = 0x50; p[33] = (byte) flags;
        return p;
    }

    private static byte[] udp4() {
        byte[] p = new byte[36];
        p[0] = 0x45; p[3] = 36; p[8] = 64; p[9] = 17;
        System.arraycopy(SRC4, 0, p, 12, 4);
        System.arraycopy(DST4, 0, p, 16, 4);
        p[20] = (byte) 0xC3; p[21] = 0x51; p[22] = 0; p[23] = 53; p[25] = 16;
        return p;
    }

    private static byte[] ip6(int next, int payload) {
        byte[] p = new byte[40 + payload];
        p[0] = 0x60; p[4] = (byte) (payload >> 8); p[5] = (byte) payload; p[6] = (byte) next; p[7] = 64;
        for (int i = 0; i < 16; i++) { p[8 + i] = (byte) (i + 1); p[24 + i] = (byte) (0x20 + i); }
        p[24] = 0x20;
        return p;
    }

    private static int sum16(byte[] d, int off, int len, long s) {
        for (int i = off; i + 1 < off + len; i += 2) s += ((d[i] & 0xFF) << 8) | (d[i + 1] & 0xFF);
        if (len % 2 == 1) s += (d[off + len - 1] & 0xFF) << 8;
        while ((s >> 16) != 0) s = (s & 0xFFFF) + (s >> 16);
        return (int) s;
    }

    @Test public void ipv4SynGetsValidRstAck() {
        byte[] r = PacketRefuser.refusal(tcp4(0x02), 40);
        assertNotNull(r);
        assertEquals(40, r.length);
        assertEquals(0xFFFF, sum16(r, 0, 20, 0));                       // checksum IP válido
        assertEquals(0xFFFF, sum16(r, 20, 20, sum16(r, 12, 8, 0) + 6 + 20)); // checksum TCP válido
        assertEquals(0x14, r[33] & 0xFF);                               // RST|ACK
        assertEquals(0x01, r[20] & 0xFF); assertEquals(0xBB, r[21] & 0xFF); // puertos invertidos
        assertEquals(4097, ((r[28] & 0xFF) << 24) | ((r[29] & 0xFF) << 16) | ((r[30] & 0xFF) << 8) | (r[31] & 0xFF));
        for (int i = 0; i < 4; i++) { assertEquals(DST4[i], r[12 + i]); assertEquals(SRC4[i], r[16 + i]); }
    }

    @Test public void nonSynAndSynAckAreDropped() {
        assertNull(PacketRefuser.refusal(tcp4(0x10), 40));
        assertNull(PacketRefuser.refusal(tcp4(0x12), 40));
        assertNull(PacketRefuser.refusal(tcp4(0x04), 40));
    }

    @Test public void ipv4UdpGetsIcmpPortUnreachable() {
        byte[] p = udp4();
        byte[] r = PacketRefuser.refusal(p, p.length);
        assertNotNull(r);
        assertEquals(1, r[9]);
        assertEquals(3, r[20]); assertEquals(3, r[21]);
        assertEquals(0xFFFF, sum16(r, 0, 20, 0));
        assertEquals(0xFFFF, sum16(r, 20, r.length - 20, 0));
        for (int i = 0; i < 28; i++) assertEquals(p[i], r[28 + i]);     // cita cabecera IP + 8 bytes
    }

    @Test public void ipv6SynGetsValidRst() {
        byte[] p = ip6(6, 20); p[40] = (byte) 0xC3; p[41] = 0x50; p[42] = 1; p[43] = (byte) 0xBB; p[47] = 9; p[52] = 0x50; p[53] = 0x02;
        byte[] r = PacketRefuser.refusal(p, p.length);
        assertNotNull(r);
        assertEquals(60, r.length);
        assertEquals(0xFFFF, sum16(r, 40, 20, sum16(r, 8, 32, 0) + 20 + 6));
        assertEquals(0x14, r[53] & 0xFF);
        assertEquals(10, r[51] & 0xFF);                               // ack = seq + 1
        assertEquals(0x20, r[8] & 0xFF);                                // origen = destino original
    }

    @Test public void ipv6UdpGetsIcmpv6Unreachable() {
        byte[] p = ip6(17, 16); p[40] = (byte) 0xC3; p[42] = 0; p[43] = 53; p[45] = 16;
        byte[] r = PacketRefuser.refusal(p, p.length);
        assertNotNull(r);
        assertEquals(58, r[6]);
        assertEquals(1, r[40]); assertEquals(4, r[41]);
        int icmpLen = r.length - 40;
        assertEquals(0xFFFF, sum16(r, 40, icmpLen, sum16(r, 8, 32, 0) + icmpLen + 58));
    }

    @Test public void malformedMulticastAndFragmentsAreDropped() {
        assertNull(PacketRefuser.refusal(null, 0));
        assertNull(PacketRefuser.refusal(new byte[10], 10));
        assertNull(PacketRefuser.refusal(tcp4(0x02), 30));              // truncado
        byte[] mc = tcp4(0x02); mc[16] = (byte) 224;
        assertNull(PacketRefuser.refusal(mc, 40));
        byte[] frag = udp4(); frag[7] = 8;
        assertNull(PacketRefuser.refusal(frag, frag.length));
        byte[] icmp = tcp4(0x02); icmp[9] = 1;
        assertNull(PacketRefuser.refusal(icmp, 40));
        assertTrue(true);
    }
}
