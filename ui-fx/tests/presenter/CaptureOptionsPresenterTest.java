package presenter;

import core.capture.GeneratorOptions;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CaptureOptionsPresenterTest {

    private static final InetAddress LOCAL = ip("192.168.1.20");

    private static CaptureOptionsPresenter live(boolean traffic, boolean probe, String host) {
        return new CaptureOptionsPresenter(false, traffic, probe, host, LOCAL);
    }

    @Test
    void simulationDisablesEverything() {
        CaptureOptionsPresenter p = new CaptureOptionsPresenter(true, true, true, "192.168.1.1", LOCAL);
        assertFalse(p.trafficControlEnabled());
        assertFalse(p.probeControlsEnabled());
        assertEquals("Simulation Mode sends no real traffic", CaptureOptionsPresenter.SIMULATION_TOOLTIP);
        assertEquals("", p.hostError(), "probe settings are ignored in simulation");
        assertTrue(p.startEnabled(true));
        assertFalse(p.needsConfirmation());
        assertFalse(p.options(Set.of("ALL")).enabled());
    }

    @Test
    void probeControlsNeedTrafficTicked() {
        assertTrue(live(false, false, "").trafficControlEnabled());
        assertFalse(live(false, false, "").probeControlsEnabled());
        assertTrue(live(true, false, "").probeControlsEnabled());
    }

    @Test
    void trafficOnlyGivesEnabledOptionsWithoutProbe() {
        CaptureOptionsPresenter p = live(true, false, "");
        assertEquals("", p.hostError());
        assertTrue(p.startEnabled(true));
        assertFalse(p.needsConfirmation());
        GeneratorOptions o = p.options(Set.of("DNS"));
        assertTrue(o.enabled());
        assertNull(o.probe());
        assertEquals(LOCAL, o.localAddress());
        assertEquals(Set.of("DNS"), o.protocols());
    }

    @Test
    void trafficOffGivesDisabledOptions() {
        assertFalse(live(false, true, "192.168.1.1").options(Set.of("ALL")).enabled());
        assertEquals("", live(false, true, "8.8.8.8").hostError(), "probe ignored while traffic is off");
    }

    @Test
    void invalidHostShowsErrorAndDisablesStart() {
        for (String host : new String[]{"8.8.8.8", "router.local", "192.168.1", ""}) {
            CaptureOptionsPresenter p = live(true, true, host);
            assertEquals("Only private addresses (10.x, 172.16-31.x, 192.168.x, 169.254.x) can be probed.",
                    p.hostError(), host);
            assertFalse(p.startEnabled(true), host);
        }
    }

    @Test
    void ownAddressHasItsOwnMessage() {
        CaptureOptionsPresenter p = live(true, true, "192.168.1.20");
        assertEquals("192.168.1.20 is this adapter's own address; pick another host.", p.hostError());
        assertFalse(p.startEnabled(true));
    }

    @Test
    void validProbeNeedsConfirmationNamingHostAndPorts() {
        CaptureOptionsPresenter p = live(true, true, " 192.168.1.1 ");
        assertEquals("", p.hostError());
        assertTrue(p.startEnabled(true));
        assertFalse(p.startEnabled(false), "duration still gates Start");
        assertTrue(p.needsConfirmation());
        assertEquals("Connect to 62 ports on 192.168.1.1? Only probe hosts you own.", p.confirmationText());
        assertEquals("192.168.1.1", p.options(Set.of("ALL")).probe().host().getHostAddress());
        assertEquals("192.168.1.1", p.probeHost());
    }

    @Test
    void noProbeHostWhenNotProbing() {
        assertNull(live(true, false, "192.168.1.1").probeHost());
        assertEquals("", live(true, false, "192.168.1.1").confirmationText());
    }

    @Test
    void unknownLocalAddressStillValidates() {
        CaptureOptionsPresenter p = new CaptureOptionsPresenter(false, true, true, "10.0.0.1", null);
        assertEquals("", p.hostError());
        assertNull(p.options(Set.of("ALL")).localAddress());
    }

    private static InetAddress ip(String literal) {
        try {
            return InetAddress.getByName(literal);
        } catch (UnknownHostException e) {
            throw new AssertionError(e);
        }
    }
}
