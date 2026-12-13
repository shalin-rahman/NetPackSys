package core.eval;

import core.evidence.PacketEvidence;
import core.evidence.SqliteEvidenceStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

public class ScenarioDatasetsTest {

    private static final Pattern PRIVATE_OR_TEST_NET = Pattern.compile(
            "^(10\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}" +
            "|172\\.(1[6-9]|2\\d|3[01])\\.\\d{1,3}\\.\\d{1,3}" +
            "|192\\.168\\.\\d{1,3}\\.\\d{1,3}" +
            "|192\\.0\\.2\\.\\d{1,3})$");

    @Test
    public void sameSeedIsDeterministicDifferentSeedDiffers() {
        ScenarioDatasets.Scenario a1 = ScenarioDatasets.baseline(42);
        ScenarioDatasets.Scenario a2 = ScenarioDatasets.baseline(42);
        assertEquals(a1.rows(), a2.rows());

        ScenarioDatasets.Scenario b = ScenarioDatasets.baseline(43);
        assertNotEquals(a1.rows(), b.rows());
    }

    @Test
    public void portScan22HostsContactingPort22MatchesTruth() {
        ScenarioDatasets.Scenario scenario = ScenarioDatasets.portScan22(7);
        Instant windowStart = (Instant) scenario.truth().get("windowStart");
        Instant windowEnd = (Instant) scenario.truth().get("windowEnd");

        Set<String> srcIpsOnPort22 = new java.util.LinkedHashSet<>();
        for (PacketEvidence row : scenario.rows()) {
            if (Integer.valueOf(22).equals(row.dstPort())
                    && !row.ts().isBefore(windowStart) && !row.ts().isAfter(windowEnd)) {
                srcIpsOnPort22.add(row.srcIp());
            }
        }

        assertEquals(scenario.truth().get("hostsContactingPort22"), srcIpsOnPort22);
    }

    @Test
    public void dnsBurstHostHasHighestDnsCountInWindow() {
        ScenarioDatasets.Scenario scenario = ScenarioDatasets.dnsBurst(11);
        Instant windowStart = (Instant) scenario.truth().get("windowStart");
        Instant windowEnd = (Instant) scenario.truth().get("windowEnd");
        String burstHost = (String) scenario.truth().get("burstHost");

        Map<String, Integer> countsBySrcIp = new HashMap<>();
        for (PacketEvidence row : scenario.rows()) {
            if ("DNS".equals(row.appProto())
                    && !row.ts().isBefore(windowStart) && !row.ts().isAfter(windowEnd)) {
                countsBySrcIp.merge(row.srcIp(), 1, Integer::sum);
            }
        }

        String maxHost = Collections.max(countsBySrcIp.entrySet(), Map.Entry.comparingByValue()).getKey();
        assertEquals(burstHost, maxHost);
        assertEquals(200, (int) countsBySrcIp.get(burstHost));
    }

    @Test
    public void slowTlsFlowDelayIsAtLeastTenTimesMedian() {
        ScenarioDatasets.Scenario scenario = ScenarioDatasets.slowTls(5);
        long slowFrameNo = (Long) scenario.truth().get("slowFlow");

        List<Double> delays = new ArrayList<>();
        PacketEvidence slowRow = null;
        for (PacketEvidence row : scenario.rows()) {
            if (row.totalDelayMs() != null) {
                delays.add(row.totalDelayMs());
            }
            if (row.frameNo() == slowFrameNo) {
                slowRow = row;
            }
        }
        assertNotNull(slowRow);

        Collections.sort(delays);
        int n = delays.size();
        double median = n % 2 == 1 ? delays.get(n / 2) : (delays.get(n / 2 - 1) + delays.get(n / 2)) / 2.0;

        assertTrue(slowRow.totalDelayMs() >= 10 * median,
                "slow flow delay " + slowRow.totalDelayMs() + " should be >= 10x median " + median);
    }

    @Test
    public void timestampsInWindowAndIpsArePrivateOrTestNet() {
        for (ScenarioDatasets.Scenario scenario : ScenarioDatasets.all(99)) {
            for (PacketEvidence row : scenario.rows()) {
                assertFalse(row.ts().isBefore(ScenarioDatasets.BASE_TIME),
                        scenario.id() + ": ts before window start");
                assertFalse(row.ts().isAfter(ScenarioDatasets.BASE_TIME.plus(ScenarioDatasets.SPAN)),
                        scenario.id() + ": ts after window end");
                assertTrue(PRIVATE_OR_TEST_NET.matcher(row.srcIp()).matches(),
                        scenario.id() + ": srcIp not private/test-net: " + row.srcIp());
                assertTrue(PRIVATE_OR_TEST_NET.matcher(row.dstIp()).matches(),
                        scenario.id() + ": dstIp not private/test-net: " + row.dstIp());
            }
        }
    }

    @Test
    public void everyScenarioLoadsIntoEvidenceStore(@TempDir Path dir) throws Exception {
        int i = 0;
        for (ScenarioDatasets.Scenario scenario : ScenarioDatasets.all(123)) {
            try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence" + (i++) + ".db"))) {
                store.insertAll(scenario.rows());
                assertEquals(scenario.rows().size(), store.count(scenario.id()));
            }
        }
    }
}
