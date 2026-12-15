package presenter;

import core.evidence.PacketEvidence;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SecurityScanPresenterTest {

    private final SecurityScanPresenter presenter = new SecurityScanPresenter();

    private static PacketEvidence row(long frameNo, String srcIp, String dstIp, int dstPort) {
        return new PacketEvidence("cap", frameNo, Instant.now(), srcIp, dstIp, 1234, dstPort,
                "TCP", "UNKNOWN", 100, 1.0, "", Map.of());
    }

    private static List<PacketEvidence> fixture() {
        return List.of(
                row(1, "10.0.0.1", "10.0.0.2", 21),
                row(2, "10.0.0.1", "10.0.0.2", 22),
                row(3, "10.0.0.1", "10.0.0.2", 23),
                row(4, "10.0.0.1", "10.0.0.9", 4444));
    }

    @Test
    void scan_validInput_runsBothDetectors() {
        SecurityScanPresenter.ScanResult result = presenter.scan("1", "1", "10", "4444", fixture());

        assertNull(result.error());
        assertFalse(result.alerts().isEmpty());
        assertTrue(result.alerts().stream().anyMatch(a -> a.type() == core.security.AlertType.PORT_SCAN));
        assertTrue(result.alerts().stream().anyMatch(a -> a.type() == core.security.AlertType.SUSPICIOUS_TRAFFIC));
    }

    @Test
    void scan_nonNumericMinPorts_namesField() {
        SecurityScanPresenter.ScanResult result = presenter.scan("abc", "1", "10", "4444", fixture());

        assertTrue(result.alerts().isEmpty());
        assertNotNull(result.error());
        assertTrue(result.error().contains("Min distinct ports"));
    }

    @Test
    void scan_windowBelowOne_errorsAndWatchlistSpacingIsTolerated() {
        SecurityScanPresenter.ScanResult badWindow = presenter.scan("1", "1", "0", "4444", fixture());
        assertNotNull(badWindow.error());
        assertTrue(badWindow.error().contains("Window"));

        SecurityScanPresenter.ScanResult tolerant = presenter.scan("1", "1", "10", " 23 , ,4444 ", fixture());
        assertNull(tolerant.error());
    }

    @Test
    void scan_watchlistPortOutOfRange_namesBadEntry() {
        SecurityScanPresenter.ScanResult result = presenter.scan("1", "1", "10", "23,70000", fixture());

        assertNotNull(result.error());
        assertTrue(result.error().contains("70000"));
    }
}
