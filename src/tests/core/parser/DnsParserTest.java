package core.parser;

import core.PacketContext;
import core.PcapPacketStub;
import core.TransportInfo;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class DnsParserTest {

    private static final TransportInfo UDP_53 = new TransportInfo(50000, 53, "UDP", 0, "-");

    /** A query header (ID 0x1234, QDCOUNT 1) followed by the encoded name "example.com" and its zero byte. */
    private static ByteArrayOutputStream queryForExampleCom() {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.writeBytes(new byte[]{0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0});
        b.write(7);
        b.writeBytes("example".getBytes());
        b.write(3);
        b.writeBytes("com".getBytes());
        b.write(0);
        return b;
    }

    private static Map<String, String> parse(byte[] payload) {
        PacketContext ctx = new PacketContext(1, new PcapPacketStub(1, payload, Instant.now(), payload.length, payload.length));
        return new DnsParser().parse(ctx, UDP_53);
    }

    @Test
    void fullQueryHasNameAndType() {
        ByteArrayOutputStream b = queryForExampleCom();
        b.writeBytes(new byte[]{0, 1, 0, 1});

        Map<String, String> m = parse(b.toByteArray());

        assertEquals("example.com", m.get("Query"));
        assertEquals("A", m.get("QueryType"));
        assertNull(m.get("Error"));
    }

    @Test
    void queryCutAfterNameKeepsTheName() {
        ByteArrayOutputStream b = queryForExampleCom();
        b.write(0);   // only one QTYPE byte captured

        Map<String, String> m = parse(b.toByteArray());

        assertEquals("example.com", m.get("Query"));
        assertNull(m.get("QueryType"));
        assertNull(m.get("Error"));
    }

    @Test
    void labelPastTheBufferKeepsEarlierLabels() {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        b.writeBytes(new byte[]{0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0});
        b.write(7);
        b.writeBytes("example".getBytes());
        b.write(20);
        b.writeBytes("co".getBytes());

        Map<String, String> m = parse(b.toByteArray());

        assertEquals("example", m.get("Query"));
        assertEquals("Truncated DNS name", m.get("Error"));
    }
}
