package presenter;

import core.evidence.PacketEvidence;
import core.security.PortScanDetector;
import core.security.SecurityAlert;
import core.security.SuspiciousTrafficDetector;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Moves Security tab input parsing and detector calls out of the view. */
public final class SecurityScanPresenter {

    public record ScanResult(List<SecurityAlert> alerts, String error) {
    }

    public ScanResult scan(String minPorts, String minHosts, String windowMinutes, String watchlist,
                            List<PacketEvidence> rows) {
        try {
            int minDistinctPorts = wholeNumberAtLeastOne(minPorts, "Min distinct ports");
            int minDistinctHosts = wholeNumberAtLeastOne(minHosts, "Min distinct hosts");
            int window = wholeNumberAtLeastOne(windowMinutes, "Window (minutes)");
            Set<Integer> watchlistPorts = parseWatchlist(watchlist);

            PortScanDetector portScanDetector =
                    new PortScanDetector(minDistinctPorts, minDistinctHosts, Duration.ofMinutes(window));
            SuspiciousTrafficDetector suspiciousTrafficDetector = new SuspiciousTrafficDetector(watchlistPorts);

            List<SecurityAlert> alerts = new ArrayList<>();
            alerts.addAll(portScanDetector.detect(rows));
            alerts.addAll(suspiciousTrafficDetector.detect(rows));
            return new ScanResult(alerts, null);
        } catch (BadInput e) {
            return new ScanResult(List.of(), e.userText);
        }
    }

    /** A threshold the user typed is unusable; {@code userText} is written here for the user, not by a library. */
    private static final class BadInput extends Exception {
        private final String userText;

        BadInput(String userText) {
            super(userText, null, false, false);
            this.userText = userText;
        }
    }

    private static int wholeNumberAtLeastOne(String text, String fieldLabel) throws BadInput {
        String trimmed = text == null ? "" : text.trim();
        int value;
        try {
            value = Integer.parseInt(trimmed);
        } catch (NumberFormatException e) {
            throw new BadInput(fieldLabel + " must be a whole number ≥ 1");
        }
        if (value < 1) {
            throw new BadInput(fieldLabel + " must be a whole number ≥ 1");
        }
        return value;
    }

    private static Set<Integer> parseWatchlist(String text) throws BadInput {
        Set<Integer> ports = new LinkedHashSet<>();
        if (text == null) {
            return ports;
        }
        for (String part : text.split(",")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int port;
            try {
                port = Integer.parseInt(trimmed);
            } catch (NumberFormatException e) {
                throw new BadInput(
                        "Watchlist port \"" + trimmed + "\" is not a valid port (1-65535)");
            }
            if (port < 1 || port > 65535) {
                throw new BadInput(
                        "Watchlist port \"" + trimmed + "\" is not a valid port (1-65535)");
            }
            ports.add(port);
        }
        return ports;
    }
}
