package core.capture;

import java.io.IOException;
import java.net.InetAddress;

/** T21: the I/O seam of {@link TrafficGenerator}. One call = one small exchange; throws IOException on failure. */
public interface TrafficActions {

    void dnsQuery(String name) throws IOException;

    /** Port 80, {@code GET / HTTP/1.1} with a Host header and {@code Connection: close}. */
    void httpGet(String host) throws IOException;

    /** Port 443, a TLS handshake with SNI, then close. */
    void httpsGet(String host) throws IOException;

    /** Short timeout; true = open, false = refused or timed out. */
    boolean tcpConnect(InetAddress host, int port) throws IOException;
}
