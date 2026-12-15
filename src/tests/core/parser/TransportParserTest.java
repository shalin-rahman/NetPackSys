package core.parser;

import core.PacketContext;
import core.PcapPacketStub;
import core.util.SyntheticPacketFactory;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TransportParserTest {

    /** A context whose current payload is {@code segment}, with a NETWORK layer carrying {@code proto}. */
    private static PacketContext contextWithSegment(int proto, byte[] segment) {
        var ctx = new PacketContext(1, new PcapPacketStub(1, segment, Instant.now(), segment.length, segment.length));
        Map<String, String> network = new LinkedHashMap<>();
        network.put("SrcIP", "10.0.0.1");
        network.put("DstIP", "10.0.0.2");
        network.put("Proto", String.valueOf(proto));
        ctx.addLayer("NETWORK", network, segment);
        return ctx;
    }

    /** A TCP segment: ports 40000 → 443, the given data-offset byte and flags, then {@code payloadLen} bytes. */
    private static byte[] tcpSegment(int headerLen, int dataOffsetByte, int flags, int payloadLen) {
        byte[] seg = new byte[headerLen + payloadLen];
        seg[0] = (byte) (40000 >> 8);
        seg[1] = (byte) (40000 & 0xFF);
        seg[2] = 0x01;
        seg[3] = (byte) 0xBB;
        seg[12] = (byte) dataOffsetByte;
        seg[13] = (byte) flags;
        for (int i = 0; i < payloadLen; i++) {
            seg[headerLen + i] = (byte) (i + 1);
        }
        return seg;
    }

    @Test
    void icmpPacketGetsNoTransportLayerAndDoesNotThrow() {
        byte[] icmp = new byte[16];
        icmp[0] = 8;
        var ctx = contextWithSegment(1, icmp);
        var networkBefore = new LinkedHashMap<>(ctx.layers().get("NETWORK"));

        assertDoesNotThrow(() -> new TransportParser().parse(ctx));

        assertFalse(ctx.layers().containsKey("TRANSPORT"));
        assertNull(ctx.transport());
        assertEquals(networkBefore, ctx.layers().get("NETWORK"));
    }

    @Test
    void tcpSynWithFortyByteHeader() {
        var ctx = contextWithSegment(6, tcpSegment(40, 0xA0, 0x02, 0));

        new TransportParser().parse(ctx);

        var t = ctx.layers().get("TRANSPORT");
        assertNotNull(t);
        assertEquals("40000", t.get("SrcPort"));
        assertEquals("443", t.get("DstPort"));
        assertEquals("TCP", t.get("Proto"));
        assertEquals("0", t.get("PayloadLen"));
        assertTrue(t.get("FlagsDesc").contains("SYN"));
        assertEquals(0, ctx.payload().length);
    }

    @Test
    void tcpWithThirtyTwoByteHeaderPassesExactPayload() {
        byte[] seg = tcpSegment(32, 0x80, 0x18, 10);
        var ctx = contextWithSegment(6, seg);

        new TransportParser().parse(ctx);

        assertEquals("10", ctx.layers().get("TRANSPORT").get("PayloadLen"));
        assertArrayEquals(Arrays.copyOfRange(seg, 32, 42), ctx.payload());
    }

    @Test
    void tcpDataOffsetBeyondSegmentIsTreatedAsMalformed() {
        byte[] seg = tcpSegment(24, 0xF0, 0x10, 0);
        var ctx = contextWithSegment(6, seg);

        assertDoesNotThrow(() -> new TransportParser().parse(ctx));

        var t = ctx.layers().get("TRANSPORT");
        assertNotNull(t);
        assertEquals("40000", t.get("SrcPort"));
        assertEquals("443", t.get("DstPort"));
        assertEquals("TCP", t.get("Proto"));
        assertEquals("0", t.get("PayloadLen"));
        assertEquals("ACK", t.get("FlagsDesc"));
        assertEquals(0, ctx.payload().length);
    }

    @Test
    void tcpDataOffsetBelowMinimumIsTreatedAsMalformed() {
        var ctx = contextWithSegment(6, tcpSegment(20, 0x10, 0x10, 6));

        assertDoesNotThrow(() -> new TransportParser().parse(ctx));

        assertEquals("0", ctx.layers().get("TRANSPORT").get("PayloadLen"));
        assertEquals(0, ctx.payload().length);
    }

    @Test
    void plainTcpAndUdpBehaviourIsUnchanged() {
        byte[] body = "hello".getBytes(StandardCharsets.US_ASCII);

        var tcpCtx = parseThroughTransport(SyntheticPacketFactory.makeEthernetIpv4TcpPacket(body, 1234, 80));
        var tcp = tcpCtx.layers().get("TRANSPORT");
        assertEquals("1234", tcp.get("SrcPort"));
        assertEquals("80", tcp.get("DstPort"));
        assertEquals("TCP", tcp.get("Proto"));
        assertEquals("5", tcp.get("PayloadLen"));
        assertArrayEquals(body, tcpCtx.payload());

        var udpCtx = parseThroughTransport(SyntheticPacketFactory.makeEthernetIpv4UdpPacket(body, 5353, 53));
        var udp = udpCtx.layers().get("TRANSPORT");
        assertEquals("5353", udp.get("SrcPort"));
        assertEquals("53", udp.get("DstPort"));
        assertEquals("UDP", udp.get("Proto"));
        assertEquals("5", udp.get("PayloadLen"));
        assertEquals("-", udp.get("Flags"));
        assertArrayEquals(body, udpCtx.payload());
    }

    private static PacketContext parseThroughTransport(byte[] frame) {
        var ctx = new PacketContext(1, new PcapPacketStub(1, frame, Instant.now(), frame.length, frame.length));
        new FrameParser("SIM").parse(ctx);
        new LinkParser().parse(ctx);
        new NetworkParser().parse(ctx);
        new TransportParser().parse(ctx);
        return ctx;
    }
}
