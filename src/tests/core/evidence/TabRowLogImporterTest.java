package core.evidence;

import core.PacketProcessor;
import core.PcapPacketStub;
import core.formatter.TabRowPacketFormatter;
import core.parser.FrameParser;
import core.parser.LinkParser;
import core.parser.NetworkParser;
import core.parser.TransportParser;
import core.support.TestOutputWriter;
import core.util.SyntheticPacketFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

public class TabRowLogImporterTest {

    private final TabRowLogImporter importer = new TabRowLogImporter();

    private List<String> formattedLinesFor(PcapPacketStub stub) {
        TestOutputWriter writer = new TestOutputWriter();
        PacketProcessor processor = new PacketProcessor(
                List.of(new FrameParser("SIM"), new LinkParser(), new NetworkParser(), new TransportParser()),
                new TabRowPacketFormatter(),
                new TestOutputWriter(),
                writer,
                Set.of("ALL"));
        processor.process(stub, stub.frameNo());
        return writer.rows();
    }

    @Test
    public void contractRoundTripHttpDnsTls() {
        PacketEvidence http = importer.parse("cap1",
                formattedLinesFor(SyntheticPacketFactory.httpRequestStub(1))).rows().get(0);
        assertEquals(1, http.frameNo());
        assertEquals("192.168.0.2", http.srcIp());
        assertEquals("142.250.193.110", http.dstIp());
        assertEquals(SyntheticPacketFactory.SIM_CLIENT_PORT, http.srcPort());
        assertEquals(SyntheticPacketFactory.SIM_HTTP_PORT, http.dstPort());
        assertEquals("TCP", http.transport());
        assertEquals("HTTP", http.appProto());

        PacketEvidence dns = importer.parse("cap1",
                formattedLinesFor(SyntheticPacketFactory.dnsQueryStub(2))).rows().get(0);
        assertEquals(2, dns.frameNo());
        assertEquals("192.168.0.2", dns.srcIp());
        assertEquals("8.8.8.8", dns.dstIp());
        assertEquals(SyntheticPacketFactory.SIM_CLIENT_PORT, dns.srcPort());
        assertEquals(SyntheticPacketFactory.SIM_DNS_PORT, dns.dstPort());
        assertEquals("UDP", dns.transport());
        assertEquals("DNS", dns.appProto());
        assertEquals(SyntheticPacketFactory.SIM_HOST, dns.info());

        PacketEvidence tls = importer.parse("cap1",
                formattedLinesFor(SyntheticPacketFactory.tlsClientHelloStub(3))).rows().get(0);
        assertEquals(3, tls.frameNo());
        assertEquals("192.168.0.2", tls.srcIp());
        assertEquals("142.250.193.110", tls.dstIp());
        assertEquals(SyntheticPacketFactory.SIM_CLIENT_PORT, tls.srcPort());
        assertEquals(SyntheticPacketFactory.SIM_TLS_PORT, tls.dstPort());
        assertEquals("TCP", tls.transport());
        assertEquals("TLS", tls.appProto());
        assertEquals(SyntheticPacketFactory.SIM_HOST, tls.info());
    }

    @Test
    public void blockMissingAppAndDelaySummaryYieldsNulls() {
        List<String> lines = List.of(
                "FRAME\tFrameNo=5\tTimestamp=2024-01-01T00:00:00.000000000Z\tLen=100",
                "NETWORK\tSrcIP=1.2.3.4\tDstIP=5.6.7.8",
                "TRANSPORT\tSrcPort=111\tDstPort=222\tProto=TCP",
                "----"
        );

        TabRowLogImporter.Result result = importer.parse("cap1", lines);

        assertEquals(1, result.rows().size());
        PacketEvidence row = result.rows().get(0);
        assertNull(row.appProto());
        assertNull(row.totalDelayMs());
        assertEquals("", row.info());
        assertEquals(100, row.length());
        assertEquals("1.2.3.4", row.srcIp());
        assertEquals(111, row.srcPort());
        assertEquals("TCP", row.transport());
    }

    @Test
    public void commaAndDotDecimalDelayParseToSameDouble() {
        List<String> lines = List.of(
                "FRAME\tFrameNo=1\tTimestamp=2024-01-01T00:00:00.000000000Z\tLen=10",
                "DELAY_SUMMARY\tTotalNodalDelay=1,234560 ms",
                "----",
                "FRAME\tFrameNo=2\tTimestamp=2024-01-01T00:00:00.000000000Z\tLen=10",
                "DELAY_SUMMARY\tTotalNodalDelay=1.234560 ms",
                "----"
        );

        TabRowLogImporter.Result result = importer.parse("cap1", lines);

        assertEquals(2, result.rows().size());
        assertEquals(1.234560, result.rows().get(0).totalDelayMs(), 0.0000001);
        assertEquals(result.rows().get(0).totalDelayMs(), result.rows().get(1).totalDelayMs());
    }

    @Test
    public void garbageBlockBetweenGoodBlocksIsSkipped() {
        List<String> lines = List.of(
                "FRAME\tFrameNo=1\tTimestamp=2024-01-01T00:00:00.000000000Z\tLen=10",
                "----",
                "GARBAGE\tFoo=bar",
                "NOISE\tBaz=qux",
                "----",
                "FRAME\tFrameNo=2\tTimestamp=2024-01-01T00:00:00.000000000Z\tLen=20",
                "----"
        );

        TabRowLogImporter.Result result = importer.parse("cap1", lines);

        assertEquals(2, result.rows().size());
        assertEquals(1, result.skippedBlocks());
        assertEquals(1, result.warnings().size());
    }

    @Test
    public void valueContainingEqualsSignIsPreserved() {
        List<String> lines = List.of(
                "FRAME\tFrameNo=1\tTimestamp=2024-01-01T00:00:00.000000000Z\tLen=10",
                "APP\tAppProto=HTTP\tFirstLine=GET /x?a=b HTTP/1.1\tPath=/x?a=b",
                "----"
        );

        TabRowLogImporter.Result result = importer.parse("cap1", lines);

        assertEquals(1, result.rows().size());
        PacketEvidence row = result.rows().get(0);
        assertEquals("GET /x?a=b HTTP/1.1", row.info());
        assertEquals("/x?a=b", row.appFields().get("Path"));
    }

    @Test
    public void importFileLoadsRowsIntoStore(@TempDir Path dir) throws Exception {
        Path logFile = dir.resolve("packet_analysis_log.txt");
        Files.write(logFile, List.of(
                "FRAME\tFrameNo=1\tTimestamp=2024-01-01T00:00:00.000000000Z\tLen=10",
                "----",
                "FRAME\tFrameNo=2\tTimestamp=2024-01-01T00:00:00.000000000Z\tLen=20",
                "----"
        ));

        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            TabRowLogImporter.Result result = importer.importFile("cap1", logFile, store);

            assertEquals(2, result.rows().size());
            assertEquals(store.count("cap1"), result.rows().size());
        }
    }
}
