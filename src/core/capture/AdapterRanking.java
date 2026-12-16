package core.capture;

import org.pcap4j.core.PcapAddress;
import org.pcap4j.core.PcapNetworkInterface;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;

/**
 * Picks the adapter a capture should start on (T20c): the first one that is actually connected, else the first
 * one that can capture at all. Plain Java so the CLI, the JavaFX dialog and tests share it without Npcap.
 */
public final class AdapterRanking {

    private AdapterRanking() {
    }

    /** What the ranking needs from a capture device; {@link #of} is the only place that reads pcap4j. */
    public record AdapterInfo(String name, String description, boolean loopback, boolean up, boolean running,
                              List<InetAddress> addresses) {
        public AdapterInfo {
            addresses = addresses == null ? List.of() : List.copyOf(addresses);
        }

        public static AdapterInfo of(PcapNetworkInterface dev) {
            List<InetAddress> addresses = new ArrayList<>();
            if (dev.getAddresses() != null) {
                for (PcapAddress address : dev.getAddresses()) {
                    if (address != null && address.getAddress() != null) {
                        addresses.add(address.getAddress());
                    }
                }
            }
            return new AdapterInfo(dev.getName(), dev.getDescription(), dev.isLoopBack(), dev.isUp(),
                    dev.isRunning(), addresses);
        }
    }

    /** False for loopback and WAN Miniport adapters; Npcap puts that text in the description, not the name. */
    public static boolean isCaptureAdapter(AdapterInfo adapter) {
        if (adapter.loopback()) {
            return false;
        }
        for (String text : new String[]{adapter.name(), adapter.description()}) {
            String lower = text == null ? "" : text.toLowerCase(Locale.ROOT);
            if (lower.contains("wan miniport") || lower.contains("loopback")) {
                return false;
            }
        }
        return true;
    }

    /** A capture adapter that is up (or running) with a routable IPv4 address; link-local alone does not count. */
    public static boolean isConnected(AdapterInfo adapter) {
        if (!isCaptureAdapter(adapter) || !(adapter.up() || adapter.running())) {
            return false;
        }
        return adapter.addresses().stream().anyMatch(address -> address instanceof Inet4Address
                && !address.isAnyLocalAddress() && !address.isLinkLocalAddress() && !address.isLoopbackAddress());
    }

    /** Index of the first connected adapter, else of the first capture adapter, else empty. */
    public static OptionalInt suggested(List<AdapterInfo> adapters) {
        for (int i = 0; i < adapters.size(); i++) {
            if (isConnected(adapters.get(i))) {
                return OptionalInt.of(i);
            }
        }
        for (int i = 0; i < adapters.size(); i++) {
            if (isCaptureAdapter(adapters.get(i))) {
                return OptionalInt.of(i);
            }
        }
        return OptionalInt.empty();
    }
}
