package processor;

import model.PacketRecord;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TableLogProcessorTest {

    private static final String FRAME_1 = "FRAME\tFrameNo=1\tUsedNetwork=SIMULATED\tLen=152\tCapLen=152\tTimestamp=2025-12-31T20:49:27Z";
    private static final String NET_1 = "NETWORK\tSrcIP=192.168.0.2\tDstIP=142.250.193.110\tTTL=64\tProto=6\tProtoName=TCP";
    private static final String TRANS_1 = "TRANSPORT\tSrcPort=51322\tDstPort=80\tProto=TCP";
    private static final String APP_1 = "APP\tAppProto=HTTP\tFirstLine=GET /index.html HTTP/1.1\tType=Request";
    private static final String SUM_1 = "DELAY_SUMMARY\tTotalNodalDelay=8.681145 ms\tBottleneck=Processing";

    private static final String FRAME_2 = "FRAME\tFrameNo=2\tUsedNetwork=SIMULATED\tLen=71\tCapLen=71\tTimestamp=2025-12-31T20:49:28Z";
    private static final String NET_2 = "NETWORK\tSrcIP=192.168.0.2\tDstIP=8.8.8.8\tProto=17\tProtoName=UDP";
    private static final String APP_2 = "APP\tAppProto=DNS\tType=Query\tQueryType=A\tQuery=example.com";
    private static final String SUM_2 = "DELAY_SUMMARY\tTotalNodalDelay=1.500000 ms";

    private final TableLogProcessor processor = new TableLogProcessor();

    @Test
    void currentLayout_oneRowPerPacket_withDelay() {
        List<PacketRecord> records = processor.process(List.of(
                FRAME_1, NET_1, TRANS_1, APP_1, SUM_1, "----",
                FRAME_2, NET_2, APP_2, SUM_2, "----"));

        assertEquals(2, records.size());
        assertRecord(records.get(0), 1, "HTTP", "GET /index.html HTTP/1.1", "8.681145 ms");
        assertRecord(records.get(1), 2, "DNS", "DNS Query example.com", "1.500000 ms");
        assertTrue(records.get(0).rawContent().contains("DELAY_SUMMARY"), "details include the delay summary");
    }

    @Test
    void blocksWrittenOutOfOrder_comeBackInFrameOrder() {
        List<PacketRecord> records = processor.process(List.of(
                FRAME_2, NET_2, APP_2, SUM_2, "----",
                FRAME_1, NET_1, TRANS_1, APP_1, SUM_1, "----"));

        assertEquals(List.of(1L, 2L), records.stream().map(PacketRecord::frameNo).toList());
        assertRecord(records.get(1), 2, "DNS", "DNS Query example.com", "1.500000 ms");
    }

    @Test
    void olderLayout_summaryBlockBeforePacket_isMergedNotDuplicated() {
        List<PacketRecord> records = processor.process(List.of(
                SUM_1, "----", FRAME_1, NET_1, TRANS_1, APP_1, "----",
                SUM_2, "----", FRAME_2, NET_2, APP_2, "----"));

        assertEquals(2, records.size(), "summary-only blocks must not become ghost rows");
        assertRecord(records.get(0), 1, "HTTP", "GET /index.html HTTP/1.1", "8.681145 ms");
        assertRecord(records.get(1), 2, "DNS", "DNS Query example.com", "1.500000 ms");
        assertTrue(records.get(0).rawContent().contains("TotalNodalDelay=8.681145 ms"));
    }

    @Test
    void mixedLayouts_inOneFile() {
        List<PacketRecord> records = processor.process(List.of(
                SUM_1, "----", FRAME_1, NET_1, APP_1, "----",
                FRAME_2, NET_2, APP_2, SUM_2, "----"));

        assertEquals(2, records.size());
        assertEquals("8.681145 ms", records.get(0).totalDelay());
        assertEquals("1.500000 ms", records.get(1).totalDelay());
    }

    @Test
    void packetWithoutSummary_hasEmptyDelay_andSummaryIsNotLeakedToNextPacket() {
        List<PacketRecord> records = processor.process(List.of(
                SUM_1, "----", FRAME_1, NET_1, "----",
                FRAME_2, NET_2, "----"));

        assertEquals(2, records.size());
        assertEquals("8.681145 ms", records.get(0).totalDelay());
        assertEquals("", records.get(1).totalDelay());
    }

    @Test
    void transportOnlyPacket_usesProtoName_andCapLenDoesNotShadowLen() {
        List<PacketRecord> records = processor.process(List.of(
                "FRAME\tFrameNo=5\tCapLen=99\tLen=60", "NETWORK\tSrcIP=1.1.1.1\tDstIP=2.2.2.2\tProtoName=TCP", "----"));

        assertEquals(1, records.size());
        assertEquals("TCP", records.get(0).protocol());
        assertEquals("60", records.get(0).length());
        assertEquals("", records.get(0).info());
    }

    @Test
    void missingFinalSeparator_lastPacketStillParsed() {
        List<PacketRecord> records = processor.process(List.of(FRAME_1, NET_1, APP_1, SUM_1));
        assertEquals(1, records.size());
        assertEquals("8.681145 ms", records.get(0).totalDelay());
    }

    @Test
    void blankLinesAndStraySeparators_areIgnored() {
        List<PacketRecord> records = processor.process(List.of(
                "", "----", "----", FRAME_1, "", NET_1, SUM_1, "----", ""));
        assertEquals(1, records.size());
    }

    @Test
    void nullOrEmptyInput_returnsNoRecords() {
        assertTrue(processor.process(null).isEmpty());
        assertTrue(processor.process(Collections.emptyList()).isEmpty());
    }

    @Test
    void transportLine_fillsSrcAndDstPort() {
        List<PacketRecord> records = processor.process(List.of(
                FRAME_1, NET_1, TRANS_1, APP_1, SUM_1, "----"));

        assertEquals(1, records.size());
        assertEquals(51322, records.get(0).srcPort());
        assertEquals(80, records.get(0).dstPort());
    }

    @Test
    void noTransportLine_portsAreNull_restUnchanged() {
        List<PacketRecord> records = processor.process(List.of(FRAME_2, NET_2, APP_2, SUM_2, "----"));

        assertEquals(1, records.size());
        assertNull(records.get(0).srcPort());
        assertNull(records.get(0).dstPort());
        assertRecord(records.get(0), 2, "DNS", "DNS Query example.com", "1.500000 ms");
    }

    private static void assertRecord(PacketRecord r, long frameNo, String proto, String info, String delay) {
        assertEquals(frameNo, r.frameNo());
        assertEquals(proto, r.protocol());
        assertEquals(info, r.info());
        assertEquals(delay, r.totalDelay());
        assertFalse(r.srcIp().isEmpty());
    }
}
