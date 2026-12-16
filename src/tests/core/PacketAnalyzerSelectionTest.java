package core;

import core.capture.AdapterRanking;
import core.capture.AdapterRanking.AdapterInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The CLI's interface choice and adapter filter, without Npcap: devices are 1-based numbers. */
class PacketAnalyzerSelectionTest {

    /** Devices 1 and 3 are active; 2 is not (e.g. a WAN Miniport). */
    private static final List<Integer> LIVE = List.of(1, 3);
    private static final IntFunction<String> NAMES = n -> "Adapter " + n;

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();

    private List<Integer> order(String choice, List<Integer> live) {
        return PacketAnalyzer.interfaceOrder(choice, live, NAMES, new PrintStream(out, true, StandardCharsets.UTF_8));
    }

    private List<String> lines() {
        return out.toString(StandardCharsets.UTF_8).lines().toList();
    }

    @ParameterizedTest
    @ValueSource(strings = {"abc", "0", "99", "2"})
    void unavailableChoiceUsesTheSuggestedAdapterWithOneMessage(String choice) {
        assertEquals(List.of(1, 3), order(choice, LIVE));
        assertEquals(List.of("Interface " + choice + " is not available; using Adapter 1."), lines());
    }

    @Test
    void validActiveChoiceIsTriedFirst() {
        assertEquals(List.of(3, 1), order("3", LIVE));
        assertTrue(lines().isEmpty());
    }

    @Test
    void noActiveAdapterFallsBackToSimulation() {
        assertTrue(order("2", List.of()).isEmpty());
        assertEquals(List.of("Interface 2 is not available; using sim."), lines());
    }

    @Test
    void simChoiceNeedsNoMessage() {
        assertTrue(order("SIM", LIVE).isEmpty());
        assertTrue(lines().isEmpty());
    }

    @Test
    void wanMiniportIsExcludedByDescription() {
        assertFalse(AdapterRanking.isCaptureAdapter(adapter("\\Device\\NPF_{x}", "WAN Miniport (IP)")));
        assertFalse(AdapterRanking.isCaptureAdapter(adapter("\\Device\\NPF_Loopback", null)));
        assertTrue(AdapterRanking.isCaptureAdapter(adapter("\\Device\\NPF_{y}", "Intel(R) Ethernet")));
        assertTrue(AdapterRanking.isCaptureAdapter(adapter("\\Device\\NPF_{z}", null)));
    }

    /** Not flagged loopback by pcap4j, so only the name/description filter (T20) decides. */
    private static AdapterInfo adapter(String name, String description) {
        return new AdapterInfo(name, description, false, true, true, List.of());
    }
}
