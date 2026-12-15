package presenter;

import core.eval.ScenarioDatasets;
import core.evidence.PacketEvidence;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReplayModelTest {

    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

    private static PacketEvidence row(long frameNo, long offsetMs, String src, String dst, Integer dstPort) {
        return new PacketEvidence("c", frameNo, T0.plusMillis(offsetMs), src, dst, 40000, dstPort,
                "TCP", null, 60, 0.1, "", Map.of());
    }

    private static List<PacketEvidence> sixScanRows() {
        // Two hits each on ports 21, 22, 23, out of order; 10.0.0.5 is the scanner, plus one reply from the target.
        return List.of(
                row(4, 3000, "10.0.0.5", "10.0.0.9", 22),
                row(1, 0, "10.0.0.5", "10.0.0.9", 21),
                row(6, 5000, "10.0.0.5", "10.0.0.9", 23),
                row(2, 1000, "10.0.0.5", "10.0.0.9", 22),
                row(5, 4000, "10.0.0.5", "10.0.0.9", 21),
                row(3, 2000, "10.0.0.5", "10.0.0.9", 23));
    }

    @Test
    void build_sortsByTime_hubIsTheSource_targetsInFirstSeenOrder() {
        ReplayModel.Replay r = ReplayModel.build(null, sixScanRows(), 500);

        assertEquals(List.of(1L, 2L, 3L, 4L, 5L, 6L), r.events().stream().map(ReplayModel.Event::frameNo).toList());
        assertEquals("10.0.0.5", r.hub());
        assertEquals(List.of("10.0.0.9:21", "10.0.0.9:22", "10.0.0.9:23"), r.targets());
        for (ReplayModel.Event e : r.events()) {
            assertEquals(e.target(), r.targets().get(e.targetIndex()));
            assertEquals("10.0.0.5", e.src());
        }
        assertEquals(List.of(0L, 1000L, 2000L, 3000L, 4000L, 5000L),
                r.events().stream().map(ReplayModel.Event::offsetMs).toList());
        assertEquals(5000, r.spanMs());
        assertFalse(r.truncated());
    }

    @Test
    void build_frameNosSelectSubset_nullMeansAll_unknownIgnored() {
        ReplayModel.Replay subset = ReplayModel.build(Set.of(2L, 4L, 99L), sixScanRows(), 500);
        assertEquals(List.of(2L, 4L), subset.events().stream().map(ReplayModel.Event::frameNo).toList());
        assertEquals(List.of("10.0.0.9:22"), subset.targets());
        assertEquals(2000, subset.spanMs());

        assertEquals(6, ReplayModel.build(null, sixScanRows(), 500).events().size());
        assertEquals(6, ReplayModel.build(List.of(), sixScanRows(), 500).events().size());
    }

    @Test
    void build_moreThanMax_truncated_progressTextSaysFirst500() {
        List<PacketEvidence> rows = new ArrayList<>();
        for (int i = 0; i < 600; i++) {
            rows.add(row(i + 1, i * 10L, "10.0.0.5", "10.0.0.9", 1 + i));
        }
        ReplayModel.Replay r = ReplayModel.build(null, rows, 500);
        assertEquals(500, r.events().size());
        assertTrue(r.truncated());
        assertTrue(ReplayModel.progressText(10, r, 1000).endsWith("(first 500)"));
    }

    @Test
    void playAt_scalesLongReplaysTo20s_speedDivides_badSpeedThrows() {
        ReplayModel.Replay tenSeconds = ReplayModel.build(null, List.of(
                row(1, 0, "a", "b", 1), row(2, 4000, "a", "b", 2), row(3, 10_000, "a", "b", 3)), 500);
        assertEquals(4000, ReplayModel.playAt(tenSeconds.events().get(1), tenSeconds, 1));
        assertEquals(10_000, ReplayModel.playAt(tenSeconds.events().get(2), tenSeconds, 1));
        assertEquals(2000, ReplayModel.playAt(tenSeconds.events().get(1), tenSeconds, 2));

        ReplayModel.Replay hundredSeconds = ReplayModel.build(null, List.of(
                row(1, 0, "a", "b", 1), row(2, 50_000, "a", "b", 2), row(3, 100_000, "a", "b", 3)), 500);
        assertEquals(20_000, ReplayModel.playAt(hundredSeconds.events().get(2), hundredSeconds, 1));
        assertTrue(ReplayModel.playAt(hundredSeconds.events().get(1), hundredSeconds, 1) <= 20_000);
        assertEquals(5_000, ReplayModel.playAt(hundredSeconds.events().get(2), hundredSeconds, 4));
        assertEquals(40_000, ReplayModel.playAt(hundredSeconds.events().get(2), hundredSeconds, 0.5));

        assertThrows(IllegalArgumentException.class,
                () -> ReplayModel.playAt(tenSeconds.events().get(0), tenSeconds, 3));
        assertEquals(10_000, ReplayModel.durationMs(tenSeconds, 1));
        assertEquals(0, ReplayModel.durationMs(ReplayModel.build(null, List.of(), 500), 1));
    }

    @Test
    void build_nullPortHasNoColon_noMatchingRowsIsEmpty() {
        ReplayModel.Replay r = ReplayModel.build(null, List.of(row(1, 0, "10.0.0.5", "10.0.0.9", null)), 500);
        assertEquals(List.of("10.0.0.9"), r.targets());

        ReplayModel.Replay empty = ReplayModel.build(Set.of(42L), sixScanRows(), 500);
        assertEquals("", empty.hub());
        assertTrue(empty.targets().isEmpty());
        assertTrue(empty.events().isEmpty());
        assertEquals(0, empty.spanMs());
        assertEquals("", ReplayModel.build(null, List.of(), 500).hub());
    }

    @Test
    void progressText_usesDotUnderGermanLocale() {
        ReplayModel.Replay r = ReplayModel.build(null, List.of(
                row(1, 0, "a", "b", 1), row(2, 12_000, "a", "b", 2)), 500);
        Locale previous = Locale.getDefault();
        Locale.setDefault(Locale.GERMANY);
        try {
            assertEquals("+3.2 s of 12.0 s · 1/2 packets", ReplayModel.progressText(1, r, 3200));
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    void group_identityUpToMax_byHostWithPortCountsPastIt() {
        ReplayModel.Replay r = ReplayModel.build(null, sixScanRows(), 500);
        ReplayModel.Grouping same = ReplayModel.group(r, 24);
        assertEquals(r.targets(), same.labels());
        assertEquals(List.of(0, 1, 2), same.nodeOfTarget());

        ReplayModel.Replay mixed = ReplayModel.build(null, List.of(
                row(1, 0, "s", "10.0.0.9", 21), row(2, 1, "s", "10.0.0.8", 22),
                row(3, 2, "s", "10.0.0.9", 23), row(4, 3, "s", "10.0.0.7", null)), 500);
        ReplayModel.Grouping grouped = ReplayModel.group(mixed, 3);
        assertEquals(List.of("10.0.0.9 (2 ports)", "10.0.0.8 (1 port)", "10.0.0.7"), grouped.labels());
        assertEquals(List.of(0, 1, 0, 2), grouped.nodeOfTarget());
    }

    @Test
    void group_moreHostsThanMax_keepsBusiestAndMergesTheRest() {
        ReplayModel.Replay r = ReplayModel.build(null, List.of(
                row(1, 0, "s", "h1", 53), row(2, 1, "s", "h2", 53), row(3, 2, "s", "h3", 53),
                row(4, 3, "s", "h4", 53), row(5, 4, "s", "h5", 53), row(6, 5, "s", "h4", 53),
                row(7, 6, "s", "h4", 53), row(8, 7, "s", "h2", 53)), 500);

        ReplayModel.Grouping g = ReplayModel.group(r, 3);

        assertEquals(List.of("h2 (1 port)", "h4 (1 port)", "3 other hosts"), g.labels());
        assertEquals(List.of(2, 0, 2, 1, 2), g.nodeOfTarget());
    }

    @Test
    void build_portScan22_hubIsScanner_port22AmongTargets() {
        ScenarioDatasets.Scenario scenario = ScenarioDatasets.portScan22(42);
        String scanner = (String) scenario.truth().get("scannerIp");
        ReplayModel.Replay r = ReplayModel.build(null, scenario.rows(), 500);

        assertEquals(scanner, r.hub());
        assertTrue(r.targets().stream().anyMatch(t -> t.endsWith(":22")));
    }
}
