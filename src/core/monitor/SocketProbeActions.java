package core.monitor;

import core.capture.SocketTrafficActions;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.IOException;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * T26: the real {@link ProbeActions}. ICMP uses {@link InetAddress#isReachable}, which on Windows sends a real ICMP
 * echo without Administrator rights. DNS queries are built by {@link SocketTrafficActions#buildDnsQuery} and sent
 * straight to the resolver, so no OS cache is involved (except for the {@code system} resolver).
 */
public final class SocketProbeActions implements ProbeActions {

    private final SecureRandom random = new SecureRandom();

    @Override
    public Optional<InetAddress> resolve(String host) {
        try {
            return Optional.of(InetAddress.getByName(host));
        } catch (IOException | SecurityException e) {
            return Optional.empty();   // unresolvable: the round records it as unreachable
        }
    }

    @Override
    public OptionalDouble icmpRtt(InetAddress address, int timeoutMs) {
        long start = System.nanoTime();
        try {
            if (address.isReachable(timeoutMs)) {
                return OptionalDouble.of(elapsedMs(start));
            }
        } catch (IOException e) {
            // no route or blocked: same as no reply
        }
        return OptionalDouble.empty();
    }

    @Override
    public OptionalDouble tcpConnectRtt(InetAddress address, int port, int timeoutMs) {
        long start = System.nanoTime();
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(address, port), timeoutMs);
            return OptionalDouble.of(elapsedMs(start));
        } catch (IOException e) {
            return OptionalDouble.empty();   // refused or timed out
        }
    }

    @Override
    public OptionalDouble dnsLookup(String resolver, String name, int timeoutMs) {
        if (MonitorConfig.SYSTEM_RESOLVER.equalsIgnoreCase(resolver)) {
            long start = System.nanoTime();
            return resolve(name).isPresent() ? OptionalDouble.of(elapsedMs(start)) : OptionalDouble.empty();
        }
        Optional<InetAddress> server = resolve(resolver);
        if (server.isEmpty()) {
            return OptionalDouble.empty();
        }
        try (DatagramSocket socket = new DatagramSocket()) {
            int id = random.nextInt(0x10000);
            byte[] query = SocketTrafficActions.buildDnsQuery(id, name);
            socket.setSoTimeout(timeoutMs);
            long start = System.nanoTime();
            socket.send(new DatagramPacket(query, query.length, server.get(), 53));
            DatagramPacket reply = new DatagramPacket(new byte[512], 512);
            socket.receive(reply);
            byte[] b = reply.getData();
            boolean sameId = reply.getLength() >= 12 && ((b[0] & 0xFF) << 8 | (b[1] & 0xFF)) == id;
            boolean noError = reply.getLength() >= 12 && (b[3] & 0x0F) == 0;
            return sameId && noError ? OptionalDouble.of(elapsedMs(start)) : OptionalDouble.empty();
        } catch (IOException e) {
            return OptionalDouble.empty();   // timeout or unreachable resolver
        }
    }

    @Override
    public ProbeRound.HttpsSample httpsTiming(String url, int timeoutMs) {
        URI uri;
        try {
            uri = URI.create(url);
        } catch (IllegalArgumentException e) {
            return ProbeRound.HttpsSample.failed(url);
        }
        String host = uri.getHost();
        if (host == null) {
            return ProbeRound.HttpsSample.failed(url);
        }
        int port = uri.getPort() > 0 ? uri.getPort() : 443;
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        long start = System.nanoTime();
        try (Socket plain = new Socket()) {
            plain.connect(new InetSocketAddress(host, port), timeoutMs);
            plain.setSoTimeout(timeoutMs);
            double connectMs = elapsedMs(start);
            long tlsStart = System.nanoTime();
            try (SSLSocket tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                    .createSocket(plain, host, port, true)) {
                tls.startHandshake();
                double tlsMs = elapsedMs(tlsStart);
                long requestStart = System.nanoTime();
                OutputStream out = tls.getOutputStream();
                out.write(("GET " + path + " HTTP/1.1\r\nHost: " + host + "\r\nUser-Agent: NetPackSys-monitor\r\n"
                        + "Connection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                out.flush();
                if (tls.getInputStream().read() < 0) {
                    return ProbeRound.HttpsSample.failed(url);
                }
                return new ProbeRound.HttpsSample(url, true, connectMs, tlsMs, elapsedMs(requestStart));
            }
        } catch (IOException e) {
            return ProbeRound.HttpsSample.failed(url);
        }
    }

    private static double elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000.0;
    }
}
