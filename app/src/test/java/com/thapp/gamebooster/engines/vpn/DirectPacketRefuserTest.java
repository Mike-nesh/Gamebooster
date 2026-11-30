package com.thapp.gamebooster.engines.vpn;

import org.junit.Test;
import java.nio.ByteBuffer;

import static org.junit.Assert.*;

/**
 * Offline regression only. No TUN, socket, device or root is needed.
 * Compare the new direct-buffer implementation against the old wire
 * format on non-DNS packets, then verify NXDOMAIN format on both families.
 */
public class DirectPacketRefuserTest {

    private static ByteBuffer direct(byte[] packet) {
        ByteBuffer buffer = ByteBuffer.allocateDirect(1600);
        buffer.put(packet);
        return buffer;
    }

    private static byte[] tcp4() {
        byte[] p = new byte[40];
        p[0] = 0x45; p[3] = 40; p[8] = 64; p[9] = 6;
        p[12] = 10; p[13] = 1; p[14] = 2; p[15] = 3;
        p[16] = 8; p[17] = 8; p[18] = 8; p[19] = 8;
        p[20] = 0x30; p[21] = 0x39;
        p[22] = 0x01; p[23] = (byte) 0xbb;
        p[24] = 0; p[25] = 0; p[26] = 0; p[27] = 7;
        p[32] = 0x50; p[33] = 2;
        return p;
    }

    private static int u16(byte[] bytes, int at) {
        return ((bytes[at] & 255) << 8) | (bytes[at + 1] & 255);
    }

    private static long checksum(byte[] bytes, int off, int size, long initial) {
        long sum = initial;
        for (int i = off; i + 1 < off + size; i += 2) {
            sum += u16(bytes, i);
        }
        if ((size & 1) != 0) sum += (bytes[off + size - 1] & 255) << 8;
        while ((sum >>> 16) != 0) sum = (sum & 65535L) + (sum >>> 16);
        return sum;
    }

    @Test public void directIpv4SynMatchesLegacyRstWire() {
        byte[] original = tcp4();
        ByteBuffer inbound = direct(original);
        ByteBuffer output = ByteBuffer.allocateDirect(1600);
        int count = PacketRefuser.refusal(inbound, original.length, output);
        assertEquals(40, count);
        byte[] encoded = new byte[count];
        output.position(0); output.get(encoded);
        assertArrayEquals(PacketRefuser.refusal(original, original.length), encoded);
        assertEquals(65535L, checksum(encoded, 0, 20, 0));
        assertEquals(65535L, checksum(encoded, 20, 20,
            checksum(encoded, 12, 8, 0) + 6 + 20));
    }

    @Test public void directIpv4DnsGetsNxdomainWithoutExternalResolver() {
        // DNS example.test: a 30-byte query. No UDP forwarding occurs.
        byte[] data = new byte[58];
        data[0] = 0x45; data[3] = 58; data[8] = 64; data[9] = 17;
        data[12] = 10; data[15] = 2;
        data[16] = 1; data[17] = 1; data[18] = 1; data[19] = 1;
        data[20] = 0x40; data[21] = 0x01;
        data[22] = 0; data[23] = 53; data[24] = 0; data[25] = 38;
        data[28] = 0x12; data[29] = 0x34;
        data[30] = 1; data[32] = 0; data[33] = 1;
        byte[] name = new byte[]{
            7,'e','x','a','m','p','l','e',4,'t','e','s','t',0,0,1,0,1
        };
        System.arraycopy(name, 0, data, 40, name.length);
        ByteBuffer answer = ByteBuffer.allocateDirect(1600);
        int len = PacketRefuser.refusal(direct(data), data.length, answer);
        assertEquals(58, len);
        byte[] bytes = new byte[len];
        answer.position(0); answer.get(bytes);
        assertEquals(17, bytes[9] & 255);
        assertEquals(53, u16(bytes, 20));
        assertEquals(0x1234, u16(bytes, 28));
        assertEquals(0x8103, u16(bytes, 30));
        assertEquals(1, u16(bytes, 32));
        assertEquals(0, u16(bytes, 34));
        assertEquals(65535L, checksum(bytes, 0, 20, 0));
        assertEquals(65535L, checksum(bytes, 20, len - 20,
            checksum(bytes, 12, 8, 0) + 17 + len - 20));
    }

    @Test public void directIpv6DnsGetsNxdomainAndValidUdpChecksum() {
        byte[] p = new byte[78];
        p[0] = 0x60;
        p[5] = 38;
        p[6] = 17;
        p[7] = 64;
        p[8] = 0x20; p[9] = 1; p[10] = 0x0d; p[11] = (byte) 0xb8;
        p[23] = 2;
        p[24] = 0x20; p[25] = 1; p[26] = 0x0d; p[27] = (byte) 0xb8;
        p[39] = 1;
        p[40] = 0x34; p[41] = 0x56;
        p[42] = 0; p[43] = 53;
        p[44] = 0; p[45] = 38;
        p[48] = 0x01; p[49] = 0x02;
        p[50] = 1; p[52] = 0; p[53] = 1;
        byte[] question = new byte[]{
            7,'e','x','a','m','p','l','e',4,'t','e','s','t',0,0,28,0,1
        };
        System.arraycopy(question, 0, p, 60, question.length);

        ByteBuffer out = ByteBuffer.allocateDirect(1600);
        int len = PacketRefuser.refusal(direct(p), p.length, out);
        assertEquals(78, len);
        byte[] answer = new byte[len];
        out.position(0); out.get(answer);
        assertEquals(17, answer[6] & 255);
        assertEquals(53, u16(answer, 40));
        assertEquals(0x8103, u16(answer, 50));
        assertEquals(65535L, checksum(answer, 40, 38,
            checksum(answer, 8, 32, 0) + 38 + 17));
    }

    @Test public void firstIpv4FragmentNeverGeneratesTcpReset() {
        byte[] fragment = tcp4();
        fragment[6] = 0x20; // MF bit set, first fragment at offset zero
        assertNull(PacketRefuser.refusal(fragment, fragment.length));
        assertEquals(0, PacketRefuser.refusal(
            direct(fragment), fragment.length, ByteBuffer.allocateDirect(1600)));
    }

    @Test public void unknownIPv6ExtensionsAndMalformedAreDropped() {
        byte[] p = new byte[48];
        p[0] = 0x60; p[5] = 8; p[6] = 44; // fragment extension
        ByteBuffer answer = ByteBuffer.allocateDirect(1600);
        assertEquals(0, PacketRefuser.refusal(direct(p), 48, answer));
        assertEquals(0, PacketRefuser.refusal(direct(p), 12, answer));
    }
    @Test public void truncatedBufferLimitIsRejectedWithoutReadingCapacity() {
        ByteBuffer input = direct(tcp4());
        input.limit(12);
        assertEquals(0, PacketRefuser.refusal(input, 40, ByteBuffer.allocateDirect(1600)));
    }

    @Test public void reusedOutputWithShortLimitStillEncodesOneWholePacket() {
        ByteBuffer output = ByteBuffer.allocateDirect(1600);
        output.limit(1);
        assertEquals(40, PacketRefuser.refusal(direct(tcp4()), 40, output));
        assertEquals(0x45, output.get(0) & 255);
        assertEquals(0x14, output.get(33) & 255); // RST + ACK
    }

    @Test public void readOnlyOrIdenticalOutputIsRejected() {
        ByteBuffer input = direct(tcp4());
        byte first = input.get(0);
        assertEquals(0, PacketRefuser.refusal(input, 40, input));
        assertEquals(first, input.get(0));
        assertEquals(0, PacketRefuser.refusal(input, 40,
            ByteBuffer.allocateDirect(1600).asReadOnlyBuffer()));
    }

}
