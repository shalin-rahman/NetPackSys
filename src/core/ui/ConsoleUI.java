package core.ui;

import core.capture.AdapterRanking;
import core.capture.AdapterRanking.AdapterInfo;
import org.pcap4j.core.PcapNetworkInterface;

import java.io.InputStream;
import java.io.PrintStream;
import java.util.List;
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
            String choice = readLine();
            if (!choice.isEmpty()) {
                initialSelection = choice;
            }
        }

        out.print("-> Enter capture duration in seconds (e.g., 10): ");
        int durationSec = parseDuration(readLine());

        out.print("-> Enter protocols to capture (e.g., HTTP,DNS,TLS,TCP,UDP, or ALL): ");
        String protocolsCSV = readLine();
        if (protocolsCSV.isEmpty()) {
            protocolsCSV = DEFAULT_PROTOCOLS;
        }

        return new UserSelection(initialSelection, durationSec, protocolsCSV);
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
