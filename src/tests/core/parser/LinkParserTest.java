package core.parser;

import core.PacketContext;
import core.PacketProcessor;
import core.PcapPacketStub;
import core.formatter.TabRowPacketFormatter;
import core.support.TestOutputWriter;
import core.util.SyntheticPacketFactory;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class LinkParserTest {

    private static final int VLAN_ID = 42;

    /** Inserts an 802.1Q tag (TPID 0x8100, VLAN 42) after the MAC addresses of an untagged frame. */
    private static byte[] tag(byte[] untagged) {
        byte[] tagged = new byte[untagged.length + 4];
        System.arraycopy(untagged, 0, tagged, 0, 12);
        tagged[12] = (byte) 0x81;
        tagged[13] = 0x00;
        tagged[14] = (byte) (VLAN_ID >> 8);
        tagged[15] = (byte) (VLAN_ID & 0xFF);
        System.arraycopy(untagged, 12, tagged, 16, untagged.length - 12);
        return tagged;
    }

    private static byte[] tcpFrame() {
        byte[] body = "GET / HTTP/1.1\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
        return SyntheticPacketFactory.makeEthernetIpv4TcpPacket(body, 51000, 8080);
    }

    private static PcapPacketStub stub(byte[] frame) {
        return new PcapPacketStub(1, frame, Instant.now(), frame.length, frame.length);
    }

    @Test
    void untaggedIpv4PayloadStartsAtIpHeader() {
        var ctx = new PacketContext(1, stub(tcpFrame()));

        new LinkParser().parse(ctx);

        assertNotNull(ctx.layers().get("LINK"));
        assertFalse(ctx.layers().containsKey("VLAN"));
        assertEquals(0x45, ctx.payload()[0] & 0xFF);
    }

    @Test
    void taggedIpv4PayloadStartsAtIpHeader() {
        var ctx = new PacketContext(1, stub(tag(tcpFrame())));

        new LinkParser().parse(ctx);

        var vlan = ctx.layers().get("VLAN");
        assertNotNull(vlan);
        assertEquals(String.valueOf(VLAN_ID), vlan.get("VLANID"));
        assertEquals("0x0800", vlan.get("EtherType"));
        assertNotNull(ctx.layers().get("LINK"));
        assertEquals(0x45, ctx.payload()[0] & 0xFF);
    }

    @Test
    void taggedTcpFrameIsParsedEndToEnd() {
        var out = new TestOutputWriter();
        var processor = new PacketProcessor(
                List.of(new FrameParser("SIM"), new LinkParser(), new NetworkParser(), new TransportParser()),
                new TabRowPacketFormatter(),
                out,
                new TestOutputWriter(),
                Set.of("ALL")
        );

        processor.process(stub(tag(tcpFrame())), 1);

        assertEquals(1, processor.getFilteredPacketCount());
        String network = rowFor(out.rows(), "NETWORK");
        assertTrue(network.contains("SrcIP=192.168.0.2"), network);
        assertTrue(network.contains("DstIP=142.250.193.110"), network);
        String transport = rowFor(out.rows(), "TRANSPORT");
        assertTrue(transport.contains("SrcPort=51000"), transport);
        assertTrue(transport.contains("DstPort=8080"), transport);
    }

    private static String rowFor(List<String> rows, String layer) {
        return rows.stream()
                .filter(r -> r.startsWith(layer + "\t"))
                .findFirst()
                .orElseGet(() -> fail("no " + layer + " row in " + rows));
    }
}
