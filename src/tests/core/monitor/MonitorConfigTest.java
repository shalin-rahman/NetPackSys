package core.monitor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

class MonitorConfigTest {

    @TempDir
    Path home;

    @Test
    void defaults_whenNothingIsSet() {
        MonitorConfig c = MonitorConfig.resolve(Map.of(), new Properties(), home);

        assertEquals(MonitorConfig.AUTO, c.gateway());
        assertEquals(List.of("1.1.1.1", "8.8.8.8", "9.9.9.9"), c.externalTargets());
        assertEquals(60, c.intervalSeconds());
        assertEquals(1.0, c.lossPct());
        assertEquals(List.of(443, 53), c.tcpPorts());
        assertTrue(c.dnsResolvers().contains(MonitorConfig.SYSTEM_RESOLVER));
        assertEquals(home.resolve(".netpacksys").resolve("monitor.db"), c.dbFile());
        assertFalse(c.hasSpeedSla());
        assertTrue(c.warnings().isEmpty());
    }

    @Test
    void envVarWinsOverFile() {
        Properties file = new Properties();
        file.setProperty("interval_seconds", "120");
        file.setProperty("pings_per_round", "7");

        MonitorConfig c = MonitorConfig.resolve(Map.of("NPS_MON_INTERVAL_SECONDS", "30"), file, home);

        assertEquals(30, c.intervalSeconds());
        assertEquals(7, c.pingsPerRound());
    }

    @Test
    void badValues_fallBackToDefaultsWithWarnings() {
        MonitorConfig c = MonitorFixtures.cfg(home, "interval_seconds", "abc", "pings_per_round", "0",
                "loss_pct", "-3", "tcp_ports", "443,x,70000");

        assertEquals(60, c.intervalSeconds());
        assertEquals(5, c.pingsPerRound());
        assertEquals(1.0, c.lossPct());
        assertEquals(List.of(443), c.tcpPorts());
        assertEquals(5, c.warnings().size());
        assertTrue(c.warnings().stream().anyMatch(w -> w.startsWith("interval_seconds must be a whole number")));
    }

    @Test
    void intervalBelowMinimum_isRejected() {
        assertEquals(60, MonitorFixtures.cfg(home, "interval_seconds", "5").intervalSeconds());
    }

    @Test
    void regionalTarget_isAddedOnce() {
        assertEquals(List.of("1.1.1.1", "8.8.8.8", "9.9.9.9", "103.1.2.3"),
                MonitorFixtures.cfg(home, "regional_target", "103.1.2.3").externalTargets());
        assertEquals(List.of("1.1.1.1"),
                MonitorFixtures.cfg(home, "targets", "1.1.1.1", "regional_target", "1.1.1.1").externalTargets());
    }

    @Test
    void tildePath_expandsToHome_andSubscribedSpeedEnablesSla() {
        MonitorConfig c = MonitorFixtures.cfg(home, "db", "~/data/m.db", "subscribed_down_mbps", "100");

        assertEquals(home.resolve("data/m.db"), c.dbFile());
        assertTrue(c.hasSpeedSla());
    }

    @Test
    void locateFile_explicitThenLocalThenParent(@TempDir Path root) throws Exception {
        Path ui = Files.createDirectories(root.resolve("ui-fx"));
        assertEquals(ui.resolve("monitor.properties"), MonitorConfig.locateFile(Map.of(), ui));

        Files.writeString(root.resolve("monitor.properties"), "targets=1.1.1.1");
        assertEquals(root.resolve("monitor.properties"), MonitorConfig.locateFile(Map.of(), ui));

        Files.writeString(ui.resolve("monitor.properties"), "targets=1.1.1.1");
        assertEquals(ui.resolve("monitor.properties"), MonitorConfig.locateFile(Map.of(), ui));

        assertEquals(Path.of("x.properties"), MonitorConfig.locateFile(Map.of("NPS_MON_CONFIG", "x.properties"), ui));
    }
}
