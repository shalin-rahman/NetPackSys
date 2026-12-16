package core.capture;

import core.capture.AdapterRanking.AdapterInfo;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Which adapter counts as connected and which one the CLI and UI suggest (T20c), without Npcap. */
class AdapterRankingTest {

    private static AdapterInfo adapter(String name, String description, boolean loopback, boolean up,
                                       String... addresses) {
        List<InetAddress> parsed = new ArrayList<>();
        for (String address : addresses) {
            try {
                parsed.add(InetAddress.getByName(address));
            } catch (UnknownHostException e) {
                throw new AssertionError("bad test literal " + address, e);
            }
        }
        return new AdapterInfo(name, description, loopback, up, up, parsed);
    }

    @Test
    void loopbackAndWanMiniportAreNotCaptureAdapters() {
        assertFalse(AdapterRanking.isCaptureAdapter(adapter("\\Device\\NPF_Loopback", null, true, true, "127.0.0.1")));
        assertFalse(AdapterRanking.isCaptureAdapter(adapter("\\Device\\NPF_{x}", "WAN Miniport (IP)", false, true)));
        assertTrue(AdapterRanking.isCaptureAdapter(adapter("\\Device\\NPF_{y}", "Intel(R) Ethernet", false, true)));
    }

    @Test
    void linkLocalIpv4OnlyIsACaptureAdapterButNotConnected() {
        AdapterInfo apipa = adapter("\\Device\\NPF_{a}", "Wi-Fi", false, true, "169.254.10.2");
        assertTrue(AdapterRanking.isCaptureAdapter(apipa));
        assertFalse(AdapterRanking.isConnected(apipa));
    }

    @Test
    void ipv6LinkLocalOnlyIsNotConnected() {
        assertFalse(AdapterRanking.isConnected(adapter("\\Device\\NPF_{b}", "Bluetooth", false, true, "fe80::1")));
    }

    @Test
    void connectedAdapterIsSuggestedOverAnEarlierDisconnectedOne() {
        List<AdapterInfo> adapters = List.of(
                adapter("\\Device\\NPF_{w}", "Wi-Fi", false, false, "fe80::2"),
                adapter("\\Device\\NPF_{e}", "Ethernet", false, true, "192.168.1.20"));
        assertTrue(AdapterRanking.isConnected(adapters.get(1)));
        assertEquals(OptionalInt.of(1), AdapterRanking.suggested(adapters));
    }

    @Test
    void withoutAConnectedAdapterTheFirstCaptureAdapterIsSuggested() {
        List<AdapterInfo> adapters = List.of(
                adapter("\\Device\\NPF_{x}", "WAN Miniport (IP)", false, true),
                adapter("\\Device\\NPF_{a}", "Wi-Fi", false, false),
                adapter("\\Device\\NPF_{b}", "Ethernet", false, true, "169.254.1.1"));
        assertEquals(OptionalInt.of(1), AdapterRanking.suggested(adapters));
    }

    @Test
    void onlyLoopbackAndWanGivesNoSuggestion() {
        List<AdapterInfo> adapters = List.of(
                adapter("\\Device\\NPF_Loopback", "Adapter for loopback traffic capture", true, true, "127.0.0.1"),
                adapter("\\Device\\NPF_{x}", "WAN Miniport (IPv6)", false, true));
        assertEquals(OptionalInt.empty(), AdapterRanking.suggested(adapters));
    }

    @Test
    void downAdapterWithRoutableAddressIsNotConnected() {
        assertFalse(AdapterRanking.isConnected(adapter("\\Device\\NPF_{d}", "Ethernet 2", false, false, "10.0.0.5")));
        assertFalse(AdapterRanking.isConnected(adapter("\\Device\\NPF_{z}", "Ethernet 3", false, true, "0.0.0.0")));
    }
}
