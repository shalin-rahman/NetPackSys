package core.capture;

/**
 * T21: what the traffic generator did during one capture. {@code dns}, {@code http} and {@code https} count
 * exchanges that completed; {@code failed} counts those that did not. Probe connects count separately.
 */
public record GeneratorReport(int dns, int http, int https, int failed, int probed, int openPorts) {

    public static final GeneratorReport NONE = new GeneratorReport(0, 0, 0, 0, 0, 0);

    public int sent() {
        return dns + http + https;
    }
}
