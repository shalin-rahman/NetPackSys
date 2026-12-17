package core.monitor;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class GatewayLocatorTest {

    private static final String WINDOWS = """
            ===========================================================================
            Interface List
             12...a4 c3 f0 11 22 33 ......Intel(R) Wi-Fi 6 AX201 160MHz
            ===========================================================================

            IPv4 Route Table
            ===========================================================================
            Active Routes:
            Network Destination        Netmask          Gateway       Interface  Metric
                      0.0.0.0          0.0.0.0      192.168.0.1    192.168.0.23     35
                      0.0.0.0          0.0.0.0       10.20.0.1       10.20.0.5     25
                      0.0.0.0          0.0.0.0         On-link       10.8.0.2      5
            ===========================================================================
            Persistent Routes:
              None
            """;

    @Test
    void windows_picksLowestMetricGateway_ignoringOnLink() {
        assertEquals(Optional.of("10.20.0.1"), GatewayLocator.parseWindows(WINDOWS));
    }

    @Test
    void linux_picksLowestMetric() {
        String out = "default via 192.168.0.1 dev wlp2s0 proto dhcp metric 600\n"
                + "default via 10.0.0.1 dev eth0 proto static metric 100\n";
        assertEquals(Optional.of("10.0.0.1"), GatewayLocator.parseLinux(out));
        assertEquals(Optional.of("192.168.8.1"), GatewayLocator.parseLinux("default via 192.168.8.1 dev wlan0\n"));
    }

    @Test
    void mac_readsGatewayLine() {
        String out = "   route to: default\ndestination: default\n       mask: default\n    gateway: 192.168.1.254\n";
        assertEquals(Optional.of("192.168.1.254"), GatewayLocator.parseMac(out));
    }

    @Test
    void emptyOrInvalidOutput_givesEmpty() {
        assertTrue(GatewayLocator.parseWindows("").isEmpty());
        assertTrue(GatewayLocator.parseLinux("default via 999.1.1.1 dev eth0").isEmpty());
        assertTrue(GatewayLocator.parseMac("nothing here").isEmpty());
    }

    @Test
    void configuredGateway_winsWithoutRunningAnything() {
        GatewayLocator locator = new GatewayLocator((cmd, timeout) -> {
            throw new AssertionError("must not run " + cmd);
        });
        assertEquals(Optional.of("192.168.50.1"), locator.locate(" 192.168.50.1 "));
    }

    @Test
    void auto_runsTheRouteCommand() {
        GatewayLocator locator = new GatewayLocator((cmd, timeout) ->
                WINDOWS + "\ndefault via 10.20.0.1 dev eth0\n    gateway: 10.20.0.1\n");
        assertEquals(Optional.of("10.20.0.1"), locator.locate(MonitorConfig.AUTO));
    }
}
