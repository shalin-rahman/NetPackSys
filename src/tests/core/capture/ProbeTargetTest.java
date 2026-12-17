package core.capture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetAddress;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class ProbeTargetTest {

    private static final InetAddress LOCAL = ip(192, 168, 1, 20);

    @ParameterizedTest
    @ValueSource(strings = {"10.1.2.3", "172.16.0.1", "172.31.255.254", "192.168.1.1", "169.254.1.1", " 192.168.1.1 "})
    void acceptsPrivateAndLinkLocal(String text) {
        Optional<ProbeTarget> target = ProbeTarget.parse(text, LOCAL);
        assertTrue(target.isPresent(), text);
        assertEquals(text.strip(), target.get().host().getHostAddress());
    }

    @ParameterizedTest
    @ValueSource(strings = {"172.15.0.1", "172.32.0.1", "8.8.8.8", "127.0.0.1", "224.0.0.1", "255.255.255.255",
            "192.168.1.20", "router.local", "192.168.1", "", "   ", "192.168.1.256", "192.168.01.1x",
            "1.2.3.4.5", "-1.0.0.0", "192.168.1.1/24", "::1"})
    void rejectsEverythingElse(String text) {
        assertTrue(ProbeTarget.parse(text, LOCAL).isEmpty(), text);
    }

    @Test
    void rejectsNull() {
        assertTrue(ProbeTarget.parse(null, LOCAL).isEmpty());
    }

    @Test
    void ownAddressCheckIsSkippedWhenLocalUnknown() {
        assertTrue(ProbeTarget.parse("192.168.1.20", null).isPresent());
    }

    @Test
    void portsAreSixtyTwoDistinctAscendingWithWatchlist() {
        List<Integer> ports = ProbeTarget.PORTS;
        assertEquals(62, ports.size());
        assertEquals(62, new HashSet<>(ports).size());
        assertTrue(ports.containsAll(List.of(23, 445, 3389)));
        for (int i = 1; i < ports.size(); i++) {
            assertTrue(ports.get(i - 1) < ports.get(i), "ascending");
        }
        assertThrows(UnsupportedOperationException.class, () -> ports.add(80));
    }

    @Test
    void hostnameIsNotLookedUp() {
        // A lookup of this name would take seconds (or hang) on most networks; parsing must return at once.
        long start = System.nanoTime();
        assertTrue(ProbeTarget.parse("nps-never-resolves.invalid", LOCAL).isEmpty());
        assertTrue(System.nanoTime() - start < 200_000_000L);
    }

    static InetAddress ip(int a, int b, int c, int d) {
        try {
            return InetAddress.getByAddress(new byte[]{(byte) a, (byte) b, (byte) c, (byte) d});
        } catch (java.net.UnknownHostException e) {
            throw new AssertionError(e);
        }
    }
}
