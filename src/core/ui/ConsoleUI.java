package core.ui;

import core.capture.AdapterRanking;
import core.capture.AdapterRanking.AdapterInfo;
import core.capture.ProbeTarget;
import org.pcap4j.core.PcapNetworkInterface;

import java.io.InputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Scanner;

public final class ConsoleUI implements AutoCloseable {
    static final String DEFAULT_INTERFACE = "sim";
    static final int DEFAULT_DURATION_SEC = 10;
    static final String DEFAULT_PROTOCOLS = "ALL";
    private static final String ANSI_GREEN = "\u001B[32m";
    private static final String ANSI_RESET = "\u001B[0m";

    private final Scanner scanner;
    private final PrintStream out;
    private final PrintStream err;
    private boolean inputClosed;

    public ConsoleUI(InputStream in, PrintStream out, PrintStream err) {
        this.scanner = new Scanner(in);
        this.out = out;
        this.err = err;
    }

    public UserSelection collect(List<PcapNetworkInterface> allDevs, List<PcapNetworkInterface> activeDevs, String suggestedIndex) {
        String initialSelection = DEFAULT_INTERFACE;

        if (activeDevs.isEmpty()) {
            err.println(" No active network interfaces found. Forcing simulated capture mode ('sim').");
        } else {
            out.println("\n Available Network Interfaces (requires Administrator privileges for capture):");
            for (int i = 0; i < allDevs.size(); i++) {
                PcapNetworkInterface dev = allDevs.get(i);
                String desc = dev.getDescription() != null ? dev.getDescription() : "No description";
                String marker = activeDevs.contains(dev) ? "" : " -";
                String line = String.format("  [%d]%s %s (%s)", i + 1, marker, dev.getName(), desc);
                if (AdapterRanking.isConnected(AdapterInfo.of(dev))) {
                    line += " (connected)";
                    // Colour only on a real terminal: no escape codes in redirected output or tests.
                    if (System.console() != null) {
                        line = ANSI_GREEN + line + ANSI_RESET;
                    }
                }
                out.println(line);
            }

            out.printf("%n-> Enter the number of the interface to capture on (Suggestion: %s), or 'sim' for simulation: ", suggestedIndex);
            initialSelection = interfaceChoice(readLine(), suggestedIndex);
        }

        out.print("-> Enter capture duration in seconds (e.g., 10): ");
        int durationSec = parseDuration(readLine());

        out.print("-> Enter protocols to capture (e.g., HTTP,DNS,TLS,TCP,UDP, or ALL): ");
        String protocolsCSV = readLine();
        if (protocolsCSV.isEmpty()) {
            protocolsCSV = DEFAULT_PROTOCOLS;
        }

        TrafficChoice traffic = asksForTraffic(initialSelection, !activeDevs.isEmpty())
                ? askTraffic() : new TrafficChoice(false, null);

        return new UserSelection(initialSelection, durationSec, protocolsCSV, traffic.generate(), traffic.probe());
    }

    /** T21: the generator answers; {@code probe} is null unless a valid host was given and confirmed. */
    record TrafficChoice(boolean generate, ProbeTarget probe) {
    }

    /** A blank answer takes the suggested adapter shown in the prompt; with no suggestion it stays in simulation. */
    static String interfaceChoice(String typed, String suggestedIndex) {
        if (typed != null && !typed.isBlank()) {
            return typed.strip();
        }
        return suggestedIndex == null || suggestedIndex.isBlank() ? DEFAULT_INTERFACE : suggestedIndex.strip();
    }

    /** Simulation Mode sends no real traffic, so the generator is only offered for a live adapter. */
    static boolean asksForTraffic(String interfaceChoice, boolean anyActive) {
        return anyActive && !"sim".equalsIgnoreCase(interfaceChoice.strip());
    }

    TrafficChoice askTraffic() {
        out.print("-> Generate test traffic during the capture (DNS/HTTP/HTTPS to example.com)? [y/N]: ");
        Answer generate = yesNo(readLine());
        if (generate == Answer.UNRECOGNISED) {
            err.println(" Not recognised; not generating traffic.");
        }
        if (generate != Answer.YES) {
            return new TrafficChoice(false, null);
        }

        out.print("-> Also probe ports on a private host you own? [y/N]: ");
        Answer probe = yesNo(readLine());
        if (probe == Answer.UNRECOGNISED) {
            err.println(" Not recognised; skipping the probe.");
        }
        if (probe != Answer.YES) {
            return new TrafficChoice(true, null);
        }

        out.print("-> Host to probe (e.g. 192.168.1.1): ");
        Optional<ProbeTarget> target = ProbeTarget.parse(readLine(), null);
        if (target.isEmpty()) {
            err.println(" " + ProbeTarget.PRIVATE_ONLY + "; skipping the probe.");
            return new TrafficChoice(true, null);
        }

        String host = target.get().host().getHostAddress();
        out.printf("-> Connect to %d ports on %s? Only probe hosts you own. [y/N]: ", ProbeTarget.PORTS.size(), host);
        if (yesNo(readLine()) != Answer.YES) {
            out.println(" Probe skipped.");
            return new TrafficChoice(true, null);
        }
        return new TrafficChoice(true, target.get());
    }

    private enum Answer { YES, NO, UNRECOGNISED }

    /** Blank (also end of input) counts as No. */
    private static Answer yesNo(String input) {
        String a = input.toLowerCase(Locale.ROOT);
        if (a.equals("y") || a.equals("yes")) {
            return Answer.YES;
        }
        if (a.isEmpty() || a.equals("n") || a.equals("no")) {
            return Answer.NO;
        }
        return Answer.UNRECOGNISED;
    }

    private int parseDuration(String input) {
        if (input.isEmpty()) {
            if (!inputClosed) {
                err.println(" Duration cannot be empty. Using default " + DEFAULT_DURATION_SEC + " seconds.");
            }
            return DEFAULT_DURATION_SEC;
        }
        try {
            int value = Integer.parseInt(input);
            if (value > 0) {
                return value;
            }
            err.println(" Duration must be a positive number. Using default " + DEFAULT_DURATION_SEC + " seconds.");
        } catch (NumberFormatException e) {
            err.println(" '" + input + "' is not a whole number. Using default " + DEFAULT_DURATION_SEC + " seconds.");
        }
        return DEFAULT_DURATION_SEC;
    }

    /** Reads one trimmed line; at end of input returns "" so every remaining prompt takes its default. */
    private String readLine() {
        if (!inputClosed && scanner.hasNextLine()) {
            return scanner.nextLine().trim();
        }
        if (!inputClosed) {
            inputClosed = true;
            out.println();
            err.println(" No more input. Using defaults for the remaining settings.");
        }
        return "";
    }

    @Override
    public void close() {
        scanner.close();
    }
}
