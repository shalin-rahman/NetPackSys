package core.parser;

import core.PacketContext;
import core.util.SyntheticPacketFactory;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NetworkParserTest {

    @Test
    void extractsIpv4Addresses() {
        var stub = SyntheticPacketFactory.httpRequestStub(10);
        var ctx = new PacketContext(10, stub);

        new FrameParser("SIM").parse(ctx);
        new LinkParser().parse(ctx);
        new NetworkParser().parse(ctx);

        var netLayer = ctx.layers().get("NETWORK");
        assertNotNull(netLayer, "NETWORK layer should be present");
        assertEquals("192.168.0.2", netLayer.get("SrcIP"));
        assertEquals("142.250.193.110", netLayer.get("DstIP"));
        assertEquals("6", netLayer.get("Proto"), "Protocol should be TCP (6)");
    }

    @Test
    void ethernetPaddingIsNotPassedOnAsPayload() {
        byte[] ip = new byte[46];             // 20-byte IP header + 20-byte TCP header + 6 bytes of padding
        ip[0] = 0x45;
        ip[3] = 40;                           // TotLen = 40
        ip[9] = 6;
        var ctx = new PacketContext(1, new core.PcapPacketStub(1, ip, java.time.Instant.now(), ip.length, ip.length));

        new NetworkParser().parse(ctx);

        assertEquals(20, ctx.payload().length, "only the TCP header, not the padding");
    }

    @Test
    void zeroTotLenKeepsTheWholeCapture() {
        byte[] ip = new byte[40];
        ip[0] = 0x45;
        ip[9] = 6;
        var ctx = new PacketContext(1, new core.PcapPacketStub(1, ip, java.time.Instant.now(), ip.length, ip.length));

        new NetworkParser().parse(ctx);

        assertEquals(20, ctx.payload().length);
    }
}


