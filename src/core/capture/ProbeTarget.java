package core.capture;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * T21: a host the opt-in TCP connect probe may target. Only private (RFC 1918) and link-local IPv4 literals are
 * accepted, so the probe can never reach a public host.
 */
public record ProbeTarget(InetAddress host) {

    /** Ports 1–60 (includes telnet 23) plus SMB 445 and RDP 3389: crosses the port-scan threshold and the watchlist. */
    public static final List<Integer> PORTS =
            Stream.concat(IntStream.rangeClosed(1, 60).boxed(), Stream.of(445, 3389)).toList();

    /** The message shown for a host {@link #parse} rejects. */
    public static final String PRIVATE_ONLY =
            "Only private addresses (10.x, 172.16-31.x, 192.168.x, 169.254.x) can be probed";

    /** Parses a dotted IPv4 literal (no hostnames, no DNS); empty unless private/link-local and not the local address. */
    public static Optional<ProbeTarget> parse(String text, InetAddress localAddress) {
        Optional<InetAddress> address = parseIpv4Literal(text);
        if (address.isEmpty()) {
            return Optional.empty();
        }
        byte[] b = address.get().getAddress();
        int first = b[0] & 0xff;
        int second = b[1] & 0xff;
        boolean allowed = first == 10
                || (first == 172 && second >= 16 && second <= 31)
                || (first == 192 && second == 168)
                || (first == 169 && second == 254);
        if (!allowed || address.get().equals(localAddress)) {
            return Optional.empty();
        }
        return Optional.of(new ProbeTarget(address.get()));
    }

    /** A strict dotted-quad parser: four decimal parts 0–255, nothing else. Never performs a lookup. */
    static Optional<InetAddress> parseIpv4Literal(String text) {
        if (text == null) {
            return Optional.empty();
        }
        String[] parts = text.strip().split("\\.", -1);
        if (parts.length != 4) {
            return Optional.empty();
        }
        byte[] bytes = new byte[4];
        for (int i = 0; i < 4; i++) {
            if (!parts[i].matches("\\d{1,3}")) {
                return Optional.empty();
            }
            int value = Integer.parseInt(parts[i]);
            if (value > 255) {
                return Optional.empty();
            }
            bytes[i] = (byte) value;
        }
        try {
            return Optional.of(InetAddress.getByAddress(bytes));
        } catch (UnknownHostException e) {
            // getByAddress only throws for a wrong-length array, which the checks above rule out.
            return Optional.empty();
        }
    }

    /** True for an IPv4 address (used to pick an adapter's address). */
    static boolean isIpv4(InetAddress address) {
        return address instanceof Inet4Address;
    }
}
