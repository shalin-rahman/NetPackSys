package core.parser;

import core.PacketContext;
import core.PcapPacketStub;
import core.TransportInfo;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HttpParserTest {

    private static Map<String, String> parse(String payloadText, int srcPort, int dstPort) {
        byte[] payload = payloadText.getBytes(StandardCharsets.US_ASCII);
        var stub = new PcapPacketStub(1, payload, Instant.now(), payload.length, payload.length);
        var ctx = new PacketContext(1, stub);
        var t = new TransportInfo(srcPort, dstPort, "TCP", payload.length, "0x00");
        return new HttpParser().parse(ctx, t);
    }

    private static Map<String, String> request(String payloadText) {
        return parse(payloadText, 51322, 80);
    }

    @Test
    void requestWithHostHeaderCapturesHost() {
        var m = request("GET /index.html HTTP/1.1\r\nHost: example.com\r\n\r\n");
        assertEquals("example.com", m.get("Host"));
    }

    @Test
    void requestWithoutHostHeaderHasNoHostKey() {
        var m = request("GET /index.html HTTP/1.1\r\nUser-Agent: test\r\n\r\n");
        assertFalse(m.containsKey("Host"));
    }

    @Test
    void responseNeverGetsHost() {
        var m = parse("HTTP/1.1 200 OK\r\nHost: example.com\r\nContent-Length: 0\r\n\r\n", 80, 51322);
        assertFalse(m.containsKey("Host"));
        assertEquals("Response", m.get("Type"));
    }

    @Test
    void hostValueIsTrimmedAndMatchedCaseInsensitively() {
        assertEquals("example.com", request("GET / HTTP/1.1\r\nHost:   example.com  \r\n\r\n").get("Host"));
        assertEquals("example.com", request("GET / HTTP/1.1\nhOsT: example.com\n\n").get("Host"));
    }

    @Test
    void existingFieldsUnchanged() {
        var req = request("GET /index.html HTTP/1.1\r\nHost: example.com\r\n\r\n");
        assertEquals("HTTP", req.get("AppProto"));
        assertEquals("Request", req.get("Type"));
        assertEquals("GET", req.get("Method"));
        assertEquals("/index.html", req.get("Path"));
        assertEquals("GET /index.html HTTP/1.1", req.get("FirstLine"));

        var resp = parse("HTTP/1.1 404 Not Found\r\n\r\n", 80, 51322);
        assertEquals("HTTP", resp.get("AppProto"));
        assertEquals("404", resp.get("StatusCode"));
        assertEquals("HTTP/1.1 404 Not Found", resp.get("FirstLine"));
        assertFalse(resp.containsKey("Method"));
    }
}
