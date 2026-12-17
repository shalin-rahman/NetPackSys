package core.monitor;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** A local HTTP server stands in for the speed-test endpoints; no real network. */
class SpeedTesterTest {

    @TempDir
    Path home;

    private HttpServer server;
    private final AtomicLong uploaded = new AtomicLong();
    private final AtomicInteger downStatus = new AtomicInteger(200);

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/down", exchange -> {
            try {
                Thread.sleep(400);   // long enough for the loaded-latency pinger to run
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            long bytes = 2 * Long.parseLong(exchange.getRequestURI().getQuery().replace("bytes=", ""));
            exchange.sendResponseHeaders(downStatus.get(), downStatus.get() == 200 ? bytes : -1);
            try (OutputStream out = exchange.getResponseBody()) {
                if (downStatus.get() == 200) {
                    byte[] chunk = new byte[8192];
                    for (long sent = 0; sent < bytes; sent += chunk.length) {
                        out.write(chunk, 0, (int) Math.min(chunk.length, bytes - sent));
                    }
                }
            } catch (IOException e) {
                // the client stops reading at its cap and closes the connection
            }
        });
        server.createContext("/up", exchange -> {
            try (InputStream in = exchange.getRequestBody()) {
                uploaded.addAndGet(in.transferTo(OutputStream.nullOutputStream()));
            }
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private SpeedTester tester(MonitorFixtures.FakeActions actions) {
        String base = "http://localhost:" + server.getAddress().getPort();
        MonitorConfig cfg = MonitorFixtures.cfg(home, "targets", "1.1.1.1", "speed_down_url", base + "/down?bytes=",
                "speed_up_url", base + "/up", "speed_down_bytes", "200000", "speed_up_bytes", "150000");
        return new SpeedTester(cfg, actions, Clock.systemUTC());
    }

    @Test
    void run_capsBothTransfers_andMeasuresLoadedLatency() throws Exception {
        MonitorFixtures.FakeActions actions = new MonitorFixtures.FakeActions();
        actions.rtt.put("1.1.1.1", 42.0);

        SpeedTester.SpeedResult r = tester(actions).run(11.0);

        assertEquals(200_000, r.downBytes(), "server sends twice the cap; the client stops at the cap");
        assertEquals(150_000, r.upBytes());
        assertEquals(150_000, uploaded.get());
        assertTrue(r.downMbps() > 0);
        assertTrue(r.upMbps() > 0);
        assertEquals(11.0, r.unloadedMs());
        assertEquals(42.0, r.loadedMs());
    }

    @Test
    void run_failingDownload_throws() {
        downStatus.set(503);
        assertThrows(IOException.class, () -> tester(new MonitorFixtures.FakeActions()).run(Double.NaN));
    }

    @Test
    void mbpsAndMedian() {
        assertEquals(8.0, SpeedTester.mbps(1_000_000, 1.0), 1e-9);
        assertTrue(Double.isNaN(SpeedTester.mbps(1, 0)));
        assertEquals(2.0, SpeedTester.median(List.of(3.0, 1.0, 2.0)));
        assertEquals(2.5, SpeedTester.median(List.of(4.0, 1.0, 2.0, 3.0)));
        assertTrue(Double.isNaN(SpeedTester.median(List.of())));
    }
}
