package core.capture;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Loopback servers only: nothing here touches the network. */
class SocketTrafficActionsTest {

    private static final InetAddress LOOPBACK = InetAddress.getLoopbackAddress();

    @Test
    void httpGetSendsRequestLineAndHostHeader() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, LOOPBACK)) {
            CompletableFuture<String> received = CompletableFuture.supplyAsync(() -> {
                try (Socket s = server.accept()) {
                    String request = readHead(s.getInputStream());
                    OutputStream out = s.getOutputStream();
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            .getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                    return request;
                } catch (IOException e) {
                    return "server error";
                }
            });
            SocketTrafficActions actions = actions(server.getLocalPort(), 0, 0);
            actions.httpGet("localhost");
            String request = received.get(5, TimeUnit.SECONDS);
            assertTrue(request.startsWith("GET / HTTP/1.1\r\n"), request);
            assertTrue(request.contains("\r\nHost: localhost\r\n"), request);
            assertTrue(request.contains("\r\nConnection: close\r\n"), request);
        }
    }

    @Test
    void httpGetWithoutAnswerFails() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, LOOPBACK)) {
            CompletableFuture<String> received = CompletableFuture.supplyAsync(() -> {
                try (Socket s = server.accept()) {
                    return readHead(s.getInputStream());    // read, then close without a response
                } catch (IOException e) {
                    return "server error";
                }
            });
            SocketTrafficActions actions = actions(server.getLocalPort(), 0, 0);
            assertThrows(IOException.class, () -> actions.httpGet("localhost"));
            assertTrue(received.get(5, TimeUnit.SECONDS).startsWith("GET / "));
        }
    }

    @Test
    void dnsQueryIsWellFormed() throws Exception {
        try (DatagramSocket server = new DatagramSocket(0, LOOPBACK)) {
            server.setSoTimeout(5000);
            CompletableFuture<byte[]> received = CompletableFuture.supplyAsync(() -> {
                try {
                    DatagramPacket p = new DatagramPacket(new byte[512], 512);
                    server.receive(p);
                    byte[] query = java.util.Arrays.copyOf(p.getData(), p.getLength());
                    byte[] reply = query.clone();
                    reply[2] = (byte) 0x81;                 // QR=1, RD=1
                    reply[3] = (byte) 0x83;                 // RA=1, NXDOMAIN
                    server.send(new DatagramPacket(reply, reply.length, p.getSocketAddress()));
                    return query;
                } catch (IOException e) {
                    return new byte[0];
                }
            });
            SocketTrafficActions actions = actions(0, 0, server.getLocalPort());
            actions.dnsQuery("nps-0123abcd.example.com");
            byte[] q = received.get(5, TimeUnit.SECONDS);

            assertEquals(0x01, q[2] & 0xff, "standard query, recursion desired");
            assertEquals(1, ((q[4] & 0xff) << 8) | (q[5] & 0xff), "QDCOUNT");
            assertEquals(0, q[6] | q[7] | q[8] | q[9] | q[10] | q[11], "AN/NS/AR counts");
            assertEquals("nps-0123abcd.example.com", readName(q, 12));
            int end = q.length;
            assertEquals(1, ((q[end - 4] & 0xff) << 8) | (q[end - 3] & 0xff), "QTYPE A");
            assertEquals(1, ((q[end - 2] & 0xff) << 8) | (q[end - 1] & 0xff), "QCLASS IN");
        }
    }

    @Test
    void dnsQueryWithoutAnswerTimesOut() throws Exception {
        try (DatagramSocket silent = new DatagramSocket(0, LOOPBACK)) {
            SocketTrafficActions actions = actions(0, 0, silent.getLocalPort());
            assertThrows(IOException.class, () -> actions.dnsQuery("nps-0123abcd.example.com"));
        }
    }

    @Test
    void overlongLabelIsRefused() {
        assertThrows(IOException.class, () -> SocketTrafficActions.buildDnsQuery(1, "a".repeat(64) + ".example.com"));
    }

    @Test
    void tcpConnectOpenAndClosedPorts() throws Exception {
        SocketTrafficActions actions = actions(0, 0, 0);
        int closedPort;
        try (ServerSocket server = new ServerSocket(0, 1, LOOPBACK)) {
            assertTrue(actions.tcpConnect(LOOPBACK, server.getLocalPort()));
            closedPort = server.getLocalPort();
        }
        assertFalse(actions.tcpConnect(LOOPBACK, closedPort));
    }

    @Test
    void bindsToTheLocalAddressWhenSet() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, LOOPBACK)) {
            CompletableFuture<InetAddress> peer = CompletableFuture.supplyAsync(() -> {
                try (Socket s = server.accept()) {
                    return s.getInetAddress();
                } catch (IOException e) {
                    return null;
                }
            });
            SocketTrafficActions actions = new SocketTrafficActions(LOOPBACK, LOOPBACK, Duration.ofSeconds(2));
            assertTrue(actions.tcpConnect(LOOPBACK, server.getLocalPort()));
            assertEquals(LOOPBACK, peer.get(5, TimeUnit.SECONDS));
        }
    }

    private static SocketTrafficActions actions(int httpPort, int httpsPort, int dnsPort) {
        return new SocketTrafficActions(null, LOOPBACK, Duration.ofMillis(500), httpPort, httpsPort, dnsPort);
    }

    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            buf.write(b);
            if (buf.toString(StandardCharsets.US_ASCII).endsWith("\r\n\r\n")) {
                break;
            }
        }
        return buf.toString(StandardCharsets.US_ASCII);
    }

    private static String readName(byte[] q, int offset) {
        StringBuilder name = new StringBuilder();
        int i = offset;
        while (q[i] != 0) {
            int len = q[i];
            if (!name.isEmpty()) {
                name.append('.');
            }
            name.append(new String(q, i + 1, len, StandardCharsets.US_ASCII));
            i += len + 1;
        }
        assertEquals(q.length - 4, i + 1, "question ends with QTYPE + QCLASS");
        return name.toString();
    }
}
