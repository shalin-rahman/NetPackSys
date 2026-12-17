package core.capture;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;

/**
 * T21: the real {@link TrafficActions}. Every socket binds to the capturing adapter's address when one is known,
 * so the packets cross that adapter. The DNS query is hand-built and sent straight to the resolver, bypassing the
 * OS cache.
 */
public final class SocketTrafficActions implements TrafficActions {

    static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(2);
    static final int PROBE_TIMEOUT_MS = 300;
    private static final int MAX_RESPONSE_BYTES = 16 * 1024;

    private final InetAddress localAddress;
    private final InetAddress dnsResolver;
    private final int timeoutMs;
    private final int httpPort;
    private final int httpsPort;
    private final int dnsPort;
    private final SecureRandom random = new SecureRandom();

    public SocketTrafficActions(InetAddress localAddress, InetAddress dnsResolver, Duration timeout) {
        this(localAddress, dnsResolver, timeout, 80, 443, 53);
    }

    public SocketTrafficActions(GeneratorOptions opts) {
        this(opts.localAddress(), opts.dnsResolver(), DEFAULT_TIMEOUT);
    }

    /** Test seam: other ports, so loopback servers can stand in for the real ones. */
    SocketTrafficActions(InetAddress localAddress, InetAddress dnsResolver, Duration timeout,
                         int httpPort, int httpsPort, int dnsPort) {
        this.localAddress = localAddress;
        this.dnsResolver = dnsResolver;
        this.timeoutMs = (int) timeout.toMillis();
        this.httpPort = httpPort;
        this.httpsPort = httpsPort;
        this.dnsPort = dnsPort;
    }

    @Override
    public void dnsQuery(String name) throws IOException {
        int id = random.nextInt(0x10000);
        byte[] query = buildDnsQuery(id, name);
        try (DatagramSocket socket = localAddress == null
                ? new DatagramSocket() : new DatagramSocket(new InetSocketAddress(localAddress, 0))) {
            socket.setSoTimeout(timeoutMs);
            socket.send(new DatagramPacket(query, query.length, dnsResolver, dnsPort));
            DatagramPacket reply = new DatagramPacket(new byte[512], 512);
            socket.receive(reply);
            if (reply.getLength() < 12) {
                throw new IOException("short DNS reply");
            }
        }
    }

    @Override
    public void httpGet(String host) throws IOException {
        try (Socket socket = connect(host, httpPort, timeoutMs)) {
            OutputStream out = socket.getOutputStream();
            out.write(("GET / HTTP/1.1\r\nHost: " + host + "\r\nUser-Agent: NetPackSys-traffic-generator\r\n"
                    + "Accept: */*\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            if (!readResponse(socket.getInputStream()).startsWith("HTTP/")) {
                throw new IOException("no HTTP response");
            }
        }
    }

    @Override
    public void httpsGet(String host) throws IOException {
        try (Socket plain = connect(host, httpsPort, timeoutMs);
             SSLSocket tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                     .createSocket(plain, host, httpsPort, true)) {
            // Creating the socket with the host name puts it in the ClientHello's SNI extension.
            tls.startHandshake();
        }
    }

    @Override
    public boolean tcpConnect(InetAddress host, int port) throws IOException {
        Socket socket;
        try {
            socket = connect(new InetSocketAddress(host, port), PROBE_TIMEOUT_MS);
        } catch (ConnectException | SocketTimeoutException e) {
            return false;
        }
        socket.close();   // open: close at once, send nothing
        return true;
    }

    private Socket connect(String host, int port, int timeout) throws IOException {
        InetSocketAddress target = new InetSocketAddress(host, port);
        if (target.isUnresolved()) {
            throw new IOException("unresolved host");
        }
        return connect(target, timeout);
    }

    private Socket connect(InetSocketAddress target, int timeout) throws IOException {
        Socket socket = new Socket();
        try {
            if (localAddress != null) {
                socket.bind(new InetSocketAddress(localAddress, 0));
            }
            socket.connect(target, timeout);
            socket.setSoTimeout(timeoutMs);
            return socket;
        } catch (IOException e) {
            socket.close();
            throw e;
        }
    }

    private static String readResponse(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[2048];
        int n;
        while (buf.size() < MAX_RESPONSE_BYTES && (n = in.read(chunk)) != -1) {
            buf.write(chunk, 0, n);
        }
        return buf.toString(StandardCharsets.US_ASCII);
    }

    /** A standard recursive query for the A record of {@code name}: header, one question, no other sections. */
    public static byte[] buildDnsQuery(int id, String name) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(id >> 8);
        out.write(id);
        out.write(0x01);   // RD
        out.write(0x00);
        out.write(0);
        out.write(1);      // QDCOUNT
        out.write(new byte[6]);
        for (String label : name.split("\\.")) {
            byte[] bytes = label.getBytes(StandardCharsets.US_ASCII);
            if (bytes.length == 0 || bytes.length > 63) {
                throw new IOException("invalid DNS label");
            }
            out.write(bytes.length);
            out.write(bytes);
        }
        out.write(0);
        out.write(new byte[]{0, 1, 0, 1});   // QTYPE A, QCLASS IN
        return out.toByteArray();
    }
}
