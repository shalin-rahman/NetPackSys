package core.monitor;

import java.net.InetAddress;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * T26: the network operations a monitoring round needs; a seam so tests run without a network. Implementations
 * never throw for an unreachable host or a timeout: they return an empty result.
 */
public interface ProbeActions {

    /** The address of {@code host} (an IP literal is returned without a lookup); empty when it can't be resolved. */
    Optional<InetAddress> resolve(String host);

    /** One ICMP echo round-trip in ms; empty when no reply arrived within {@code timeoutMs}. */
    OptionalDouble icmpRtt(InetAddress address, int timeoutMs);

    /** TCP connect time in ms; empty when refused or timed out. */
    OptionalDouble tcpConnectRtt(InetAddress address, int port, int timeoutMs);

    /** Time for an A-record lookup of {@code name} via {@code resolver} (an IP, or {@code "system"}); empty on failure. */
    OptionalDouble dnsLookup(String resolver, String name, int timeoutMs);

    /** Connect / TLS handshake / first-byte timings of one HTTPS GET; {@link ProbeRound.HttpsSample#failed} on failure. */
    ProbeRound.HttpsSample httpsTiming(String url, int timeoutMs);
}
