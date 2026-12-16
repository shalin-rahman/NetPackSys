package presenter;

import core.security.AlertType;
import model.PacketRecord;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ViewFormatTest {

    private static PacketRecord record(long frameNo, String srcIp, String dstIp, String protocol, String info) {
        return new PacketRecord(frameNo, "2026-01-01T00:00:00.000000000Z", srcIp, dstIp, null, null, protocol, "100", info, "1 ms", "raw");
    }

    private static PacketRecord recordWithPorts(long frameNo, Integer srcPort, Integer dstPort) {
        return new PacketRecord(frameNo, "2026-01-01T00:00:00.000000000Z", "1.1.1.1", "2.2.2.2",
                srcPort, dstPort, "TCP", "100", "info", "1 ms", "raw");
    }

    @Test
    void numericComparator_ordersByLeadingNumber() {
        var cmp = ViewFormat.numericComparator();
        assertTrue(cmp.compare("2", "10") < 0);
        assertTrue(cmp.compare("1.5 ms", "12 ms") < 0);
        assertTrue(cmp.compare("", "1") > 0);
        assertTrue(cmp.compare("n/a", "1") > 0);
    }

    @Test
    void matches_blankQueryAlwaysTrue() {
        PacketRecord r = record(1, "1.1.1.1", "2.2.2.2", "TCP", "info");
        assertTrue(ViewFormat.matches(r, null));
        assertTrue(ViewFormat.matches(r, ""));
        assertTrue(ViewFormat.matches(r, "   "));
    }

    @Test
    void matches_andAcrossTermsCaseInsensitive() {
        PacketRecord dnsRow = record(1, "1.1.1.1", "8.8.8.8", "DNS", "query 8.8.8.8");
        PacketRecord tcpRow = record(2, "1.1.1.1", "8.8.8.8", "TCP", "SYN");

        assertTrue(ViewFormat.matches(dnsRow, "dns 8.8"));
        assertTrue(ViewFormat.matches(dnsRow, "DNS 8.8"));
        assertFalse(ViewFormat.matches(tcpRow, "dns 8.8"));
    }

    @Test
    void matches_byFrameNo() {
        PacketRecord r = record(42, "1.1.1.1", "2.2.2.2", "TCP", "info");
        assertTrue(ViewFormat.matches(r, "42"));
    }

    @Test
    void matches_byPort() {
        PacketRecord r = recordWithPorts(1, 51322, 443);
        assertTrue(ViewFormat.matches(r, "443"));
        assertTrue(ViewFormat.matches(r, "51322"));
        assertFalse(ViewFormat.matches(r, "9999"));

        PacketRecord noPorts = recordWithPorts(2, null, null);
        assertTrue(ViewFormat.matches(noPorts, ""));
    }

    @Test
    void matches_transportNameFromRawBlock() {
        PacketRecord plain = withRaw("UNKNOWN", "FRAME\tFrameNo=1\nTRANSPORT\tSrcPort=50000\tDstPort=22\tProto=TCP\n----\n");
        PacketRecord http = withRaw("HTTP", "FRAME\tFrameNo=1\nTRANSPORT\tProto=TCP\n");
        PacketRecord udp = withRaw("DNS", "FRAME\tFrameNo=1\nTRANSPORT\tSrcPort=1\tProto=UDP\tPayloadLen=4\n");
        PacketRecord icmp = withRaw("ICMP", "FRAME\tFrameNo=1\nNETWORK\tProto=1\tProtoName=ICMP\n");

        assertTrue(ViewFormat.matches(plain, "TCP"));
        assertTrue(ViewFormat.matches(http, "tcp http"));
        assertTrue(ViewFormat.matches(udp, "udp"));
        assertFalse(ViewFormat.matches(udp, "tcp"));
        assertFalse(ViewFormat.matches(icmp, "tcp"));
        assertFalse(ViewFormat.matches(withRaw("UNKNOWN", null), "tcp"));
    }

    private static PacketRecord withRaw(String protocol, String raw) {
        return new PacketRecord(1, "t", "1.1.1.1", "2.2.2.2", null, null, protocol, "60", "", "1 ms", raw);
    }

    @Test
    void protocolStyleClass_mapsKnownAndUnknown() {
        assertEquals("proto-tcp", ViewFormat.protocolStyleClass("TCP"));
        assertEquals("proto-tls", ViewFormat.protocolStyleClass("tls"));
        assertEquals("proto-other", ViewFormat.protocolStyleClass("ICMP"));
        assertEquals("proto-other", ViewFormat.protocolStyleClass(null));
    }

    @Test
    void statusLine_formsAllVariants() {
        assertEquals("log.txt · 10 packets (showing 3) · 09:00 → 09:05",
                ViewFormat.statusLine("log.txt", 3, 10, "09:00", "09:05"));
        assertEquals("log.txt · 10 packets · 09:00 → 09:05",
                ViewFormat.statusLine("log.txt", 10, 10, "09:00", "09:05"));
        assertEquals("log.txt · no packets", ViewFormat.statusLine("log.txt", 0, 0, null, null));
        assertEquals("log.txt · 5 packets", ViewFormat.statusLine("log.txt", 5, 5, null, null));
    }

    @Test
    void humanize_coversBothAlertTypes() {
        assertEquals("Port scan", ViewFormat.humanize(AlertType.PORT_SCAN));
        assertEquals("Suspicious traffic", ViewFormat.humanize(AlertType.SUSPICIOUS_TRAFFIC));
    }

    @Test
    void percent_roundsToWholeNumber() {
        assertEquals("85%", ViewFormat.percent(0.853));
        assertEquals("100%", ViewFormat.percent(1.0));
    }

    @Test
    void toCsv_quotesSpecialFieldsAndHandlesHeaderOnly() {
        String plain = ViewFormat.toCsv(List.of("a", "b"), List.of(List.of("1", "2")));
        assertEquals("a,b\r\n1,2\r\n", plain);

        String quoted = ViewFormat.toCsv(List.of("a"), List.of(List.of("has,comma and \"quote\"")));
        assertEquals("a\r\n\"has,comma and \"\"quote\"\"\"\r\n", quoted);

        String newline = ViewFormat.toCsv(List.of("a"), List.of(List.of("line1\nline2")));
        assertEquals("a\r\n\"line1\nline2\"\r\n", newline);

        String headerOnly = ViewFormat.toCsv(List.of("a", "b"), List.of());
        assertEquals("a,b\r\n", headerOnly);
        assertEquals(1, headerOnly.strip().lines().count());
    }

    @Test
    void toCsv_neutralisesFormulaCellsButKeepsNumbers() {
        String csv = ViewFormat.toCsv(List.of("a"), List.of(
                List.of("=HYPERLINK(\"x\")"), List.of("@SUM(1)"), List.of("-cmd"), List.of("+0.001200 s"), List.of("-5")));
        assertEquals("a\r\n\"'=HYPERLINK(\"\"x\"\")\"\r\n'@SUM(1)\r\n'-cmd\r\n+0.001200 s\r\n-5\r\n", csv);
    }

    @Test
    void relativeTime_computesOffsetFromFirst() {
        String first = "2026-01-01T00:00:00.000000000Z";
        assertEquals("+0.000000 s", ViewFormat.relativeTime(first, first));
        assertEquals("+1.500000 s", ViewFormat.relativeTime("2026-01-01T00:00:01.500000000Z", first));
        assertEquals("not-a-timestamp", ViewFormat.relativeTime("not-a-timestamp", first));
    }

    @Test
    void protocolsCsv_emptyOrAllGivesAll_elseSortedCsv() {
        assertEquals("ALL", ViewFormat.protocolsCsv(java.util.Set.of()));
        assertEquals("ALL", ViewFormat.protocolsCsv(java.util.Set.of("ALL", "TCP")));
        assertEquals("DNS,TLS", ViewFormat.protocolsCsv(java.util.Set.of("TLS", "DNS")));
    }

    @Test
    void motionMillis_zeroesWhenAnimationsOff() {
        assertEquals(300, ViewFormat.motionMillis(300, true));
        assertEquals(0, ViewFormat.motionMillis(300, false));
        assertEquals(0, ViewFormat.motionMillis(-5, true));
    }
}
