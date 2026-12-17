package core;

import core.capture.AdapterRanking;
import core.capture.AdapterRanking.AdapterInfo;
import core.capture.GeneratorOptions;
import core.capture.ProbeTarget;
import core.ui.ConsoleUI;
import core.ui.UserSelection;
import org.pcap4j.core.PcapNativeException;
import org.pcap4j.core.PcapNetworkInterface;
import org.pcap4j.core.Pcaps;

import java.io.PrintStream;
import java.util.*;
import java.util.function.IntFunction;
import java.util.stream.Collectors;

public class PacketAnalyzer {

    public static void main(String[] args) throws Exception {

        String initialSelection = "sim";
        int durationSec = 10;
        String protocolsCSV = "ALL";
        boolean generateTraffic = false;
        ProbeTarget probe = null;

        List<PcapNetworkInterface> allDevs = Collections.emptyList();
        List<PcapNetworkInterface> activeDevs = Collections.emptyList();

        String finalUsedNetwork = "N/A";
        final String OUTPUT_FILE = "packet_analysis_log.txt";

        try {
            allDevs = Pcaps.findAllDevs();
            activeDevs = allDevs.stream()
                    .filter(dev -> AdapterRanking.isCaptureAdapter(AdapterInfo.of(dev)))
                    .collect(Collectors.toList());
        } catch (PcapNativeException | UnsatisfiedLinkError e) {
            // No Npcap/libpcap: still ask for duration and protocols, in simulation mode.
            System.err.println("❌ Failed to list interfaces (is Npcap installed?). Using simulation mode.");
            allDevs = Collections.emptyList();
            activeDevs = Collections.emptyList();
        }

        OptionalInt suggested = AdapterRanking.suggested(allDevs.stream().map(AdapterInfo::of).toList());
        try {
            String suggestedIndex = String.valueOf(suggested.orElse(0) + 1);
            try (ConsoleUI ui = new ConsoleUI(System.in, System.out, System.err)) {
                UserSelection selection = ui.collect(allDevs, activeDevs, suggestedIndex);
                initialSelection = Optional.ofNullable(selection.interfaceSelection()).orElse("sim");
                durationSec = selection.durationSec() > 0 ? selection.durationSec() : 10;
                protocolsCSV = Optional.ofNullable(selection.protocolsCsv()).filter(s -> !s.isEmpty()).orElse("ALL");
                generateTraffic = selection.generateTraffic();
                probe = selection.probe();
            }

        } catch (Exception e) {
            System.err.println("❌ Could not read your choices. Using default values.");
            initialSelection = "sim";
            if (durationSec <= 0) durationSec = 10;
        }

        if (durationSec <= 0) {
            durationSec = 10;
        }
        if (initialSelection == null) {
            initialSelection = "sim";
        }

        final Set<String> protocols = Config.parseProtocols(protocolsCSV);


        System.out.printf(" Protocols selected: %s (Output logged to console AND %s)%n", protocols, OUTPUT_FILE);

        List<Integer> liveInterfaceIndices = new ArrayList<>();
        for (int i = 0; i < allDevs.size(); i++) {
            if (activeDevs.contains(allDevs.get(i))) {
                liveInterfaceIndices.add(i + 1);
            }
        }
        // The suggested (connected) adapter is the fallback when the choice is unavailable.
        suggested.ifPresent(i -> {
            liveInterfaceIndices.remove(Integer.valueOf(i + 1));
            liveInterfaceIndices.add(0, i + 1);
        });

        final List<PcapNetworkInterface> devs = allDevs;
        List<Integer> tryOrder = interfaceOrder(initialSelection, liveInterfaceIndices,
                n -> displayName(devs.get(n - 1)), System.out);
        boolean isSimulation = tryOrder.isEmpty();

        boolean successfulCapture = false;

        if (isSimulation) {
            final String currentUsedNetwork = "SIMULATED";
            System.out.println("🧪 Running in SIMULATION mode.");
            finalUsedNetwork = currentUsedNetwork;
            Config cfg = new Config("sim", currentUsedNetwork, durationSec, protocols, OUTPUT_FILE);
            long processedPackets = new PacketAnalyzerApp(cfg).run();
            successfulCapture = processedPackets > 0;
        }

        else {
            int currentIfaceIndex = 0;

            while (!successfulCapture && currentIfaceIndex < tryOrder.size()) {
                int interfaceNumber = tryOrder.get(currentIfaceIndex);
                PcapNetworkInterface selectedDev = allDevs.get(interfaceNumber - 1);

                final String currentUsedNetwork = displayName(selectedDev);
                final String ifaceName = selectedDev.getName();

                System.out.printf("\n=======================================================\n");
                System.out.printf("Attempting capture on: [%d] %s\n", interfaceNumber, currentUsedNetwork);
                System.out.printf("=======================================================\n");

                try {
                    Config cfg = new Config(ifaceName, currentUsedNetwork, durationSec, protocols, OUTPUT_FILE);
                    GeneratorOptions generator = generateTraffic
                            ? GeneratorOptions.live(protocols, adapterIpv4(selectedDev), probe)
                            : GeneratorOptions.disabled();
                    long processedPackets = new PacketAnalyzerApp(cfg, generator).run();

                    if (processedPackets > 0) {
                        System.out.printf(" Capture successful with %d packets on %s.\n", processedPackets, currentUsedNetwork);
                        finalUsedNetwork = currentUsedNetwork;
                        successfulCapture = true;
                    } else {
                        System.out.printf(" Capture yielded 0 matching packets on %s. Retrying on next active interface.\n", currentUsedNetwork);
                    }
                } catch (PcapNativeException e) {
                    System.err.printf(" Could not open %s for capture (run as Administrator with Npcap installed). Retrying on next active interface.\n", currentUsedNetwork);
                } catch (Throwable t) {
                    if (t instanceof core.capture.CaptureFailedException cfe && cfe.packetsBeforeFailure() > 0) {
                        // A retry would reopen OUTPUT_FILE and overwrite these packets, so keep the partial log.
                        System.err.printf(" Capture stopped early after %d packets on %s. Keeping the partial log.\n",
                                cfe.packetsBeforeFailure(), currentUsedNetwork);
                        finalUsedNetwork = currentUsedNetwork + " (stopped early after " + cfe.packetsBeforeFailure() + " packets)";
                        successfulCapture = true;
                    } else if (t instanceof core.capture.CaptureFailedException) {
                        System.err.printf(" Capture failed on %s before any packet was logged. Retrying on next active interface.\n", currentUsedNetwork);
                    } else {
                        System.err.printf(" Unexpected error during capture on %s. Retrying on next active interface.\n", currentUsedNetwork);
                    }
                }

                currentIfaceIndex++;
            }
        }

        if (!successfulCapture) {
            System.out.println("\n--- FINAL STATUS ---\nFailed to capture packets after trying all available active interfaces.");
        } else {
            System.out.printf("\n--- FINAL STATUS ---\nSuccessfully captured packets on %s.\n", finalUsedNetwork);
        }
    }

    /**
     * The 1-based device numbers to try, in order, for the user's {@code choice}; empty means simulation mode.
     * A valid active choice comes first, then the other active adapters as fallbacks. Any other choice prints one
     * line and starts from the suggested (first active) adapter, or simulation when none is active.
     */
    static List<Integer> interfaceOrder(String choice, List<Integer> liveNumbers, IntFunction<String> nameOf,
                                        PrintStream out) {
        String trimmed = choice == null ? "sim" : choice.strip();
        if ("sim".equalsIgnoreCase(trimmed)) {
            return List.of();
        }
        Integer chosen = trimmed.matches("\\d{1,9}") ? Integer.valueOf(trimmed) : null;
        if (chosen == null || !liveNumbers.contains(chosen)) {
            String fallback = liveNumbers.isEmpty() ? "sim" : nameOf.apply(liveNumbers.get(0));
            out.printf("Interface %s is not available; using %s.%n", trimmed, fallback);
            return List.copyOf(liveNumbers);
        }
        List<Integer> order = new ArrayList<>();
        order.add(chosen);
        liveNumbers.stream().filter(n -> !n.equals(chosen)).forEach(order::add);
        return order;
    }

    /** T21: the adapter's first IPv4 address, so generated traffic leaves through it; null when it has none. */
    private static java.net.InetAddress adapterIpv4(PcapNetworkInterface dev) {
        return GeneratorOptions.firstIpv4(dev.getAddresses().stream()
                .map(org.pcap4j.core.PcapAddress::getAddress).toList());
    }

    private static String displayName(PcapNetworkInterface dev) {
        return dev.getDescription() != null ? dev.getDescription() : dev.getName();
    }
}


