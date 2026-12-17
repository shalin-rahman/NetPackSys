package presenter;

import core.capture.GeneratorOptions;
import core.capture.ProbeTarget;

import java.net.InetAddress;
import java.util.Optional;
import java.util.Set;

/**
 * T21: the traffic-generator and port-probe controls of the New Capture dialog. Holds the enable rules, the host
 * validation message and the confirmation text; the dialog only wires its controls to these.
 *
 * @param simulation   Simulation Mode is selected (it sends no real traffic)
 * @param traffic      "Generate test traffic" is ticked
 * @param probe        "Also probe ports on:" is ticked
 * @param host         the probe host field's text
 * @param localAddress the selected adapter's IPv4 address, or null when unknown
 */
public record CaptureOptionsPresenter(boolean simulation, boolean traffic, boolean probe, String host,
                                      InetAddress localAddress) {

    public static final String TRAFFIC_LABEL = "Generate test traffic (DNS, HTTP, HTTPS to example.com)";
    public static final String PROBE_LABEL = "Also probe ports on:";
    public static final String HOST_PROMPT = "192.168.1.1";
    public static final String SIMULATION_TOOLTIP = "Simulation Mode sends no real traffic";

    public boolean trafficControlEnabled() {
        return !simulation;
    }

    public boolean probeControlsEnabled() {
        return !simulation && traffic;
    }

    private boolean probing() {
        return probeControlsEnabled() && probe;
    }

    private Optional<ProbeTarget> target() {
        return probing() ? ProbeTarget.parse(host, localAddress) : Optional.empty();
    }

    /** Empty when the host is valid or not in use; otherwise the inline error under the host field. */
    public String hostError() {
        if (!probing() || target().isPresent()) {
            return "";
        }
        Optional<ProbeTarget> ignoringOwnAddress = ProbeTarget.parse(host, null);
        if (ignoringOwnAddress.isPresent()) {
            return ignoringOwnAddress.get().host().getHostAddress() + " is this adapter's own address; pick another host.";
        }
        return ProbeTarget.PRIVATE_ONLY + ".";
    }

    public boolean startEnabled(boolean durationValid) {
        return durationValid && hostError().isEmpty();
    }

    /** Start asks for confirmation before every probe. */
    public boolean needsConfirmation() {
        return target().isPresent();
    }

    public String confirmationText() {
        return target().map(t -> "Connect to " + ProbeTarget.PORTS.size() + " ports on "
                + t.host().getHostAddress() + "? Only probe hosts you own.").orElse("");
    }

    /** The probe host for the result message, or null when no probe runs. */
    public String probeHost() {
        return target().map(t -> t.host().getHostAddress()).orElse(null);
    }

    public GeneratorOptions options(Set<String> protocols) {
        if (simulation || !traffic) {
            return GeneratorOptions.disabled();
        }
        return GeneratorOptions.live(protocols, localAddress, target().orElse(null));
    }
}
