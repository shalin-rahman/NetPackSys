package core.capture;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.Set;

/**
 * T21: settings for {@link TrafficGenerator}. Null components take their defaults: hosts example.com/.org/.net,
 * resolver 1.1.1.1, interval 500 ms (never below 200 ms), protocols ALL. {@code localAddress} null lets the OS
 * choose; {@code probe} null means no port probe.
 */
public record GeneratorOptions(boolean enabled, InetAddress localAddress, List<String> hosts, InetAddress dnsResolver,
                               Duration interval, Set<String> protocols, ProbeTarget probe) {

    public static final List<String> DEFAULT_HOSTS = List.of("example.com", "example.org", "example.net");
    public static final String DNS_ENV = "NPS_GEN_DNS";
    static final Duration DEFAULT_INTERVAL = Duration.ofMillis(500);
    static final Duration MIN_INTERVAL = Duration.ofMillis(200);
    private static final InetAddress DEFAULT_RESOLVER = ProbeTarget.parseIpv4Literal("1.1.1.1").orElseThrow();

    public GeneratorOptions {
        hosts = hosts == null || hosts.isEmpty() ? DEFAULT_HOSTS : List.copyOf(hosts);
        dnsResolver = dnsResolver == null ? DEFAULT_RESOLVER : dnsResolver;
        interval = interval == null ? DEFAULT_INTERVAL : interval;
        if (interval.compareTo(MIN_INTERVAL) < 0) {
            interval = MIN_INTERVAL;
        }
        protocols = protocols == null || protocols.isEmpty() ? Set.of("ALL") : Set.copyOf(protocols);
    }

    public static GeneratorOptions disabled() {
        return new GeneratorOptions(false, null, null, null, null, null, null);
    }

    /** Generator on, for a live capture; the resolver comes from {@code NPS_GEN_DNS} when that is an IPv4 literal. */
    public static GeneratorOptions live(Set<String> protocols, InetAddress localAddress, ProbeTarget probe) {
        return live(protocols, localAddress, probe, System.getenv(DNS_ENV));
    }

    static GeneratorOptions live(Set<String> protocols, InetAddress localAddress, ProbeTarget probe, String dnsOverride) {
        InetAddress resolver = ProbeTarget.parseIpv4Literal(dnsOverride).orElse(DEFAULT_RESOLVER);
        return new GeneratorOptions(true, localAddress, null, resolver, null, protocols, probe);
    }

    /** The first IPv4 address in {@code addresses}, or null (an adapter's {@code getAddresses()} mapped to addresses). */
    public static InetAddress firstIpv4(List<InetAddress> addresses) {
        if (addresses == null) {
            return null;
        }
        return addresses.stream().filter(ProbeTarget::isIpv4).findFirst().orElse(null);
    }

    public GeneratorOptions withoutProbe() {
        return new GeneratorOptions(enabled, localAddress, hosts, dnsResolver, interval, protocols, null);
    }
}
