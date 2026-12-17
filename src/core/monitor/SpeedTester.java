package core.monitor;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * T26: a manual throughput test (never scheduled, so it never competes with normal use). It downloads at most
 * {@code speed_down_bytes}, then uploads {@code speed_up_bytes} of zeros generated on the fly (nothing is buffered), and
 * measures latency to the first external target while the download runs ("loaded" latency, bufferbloat).
 */
public final class SpeedTester {

    /** Mbps are 10^6 bits per second. Latencies are NaN when not measured. */
    public record SpeedResult(Instant ts, double downMbps, double upMbps, double unloadedMs, double loadedMs,
                              long downBytes, long upBytes) {
    }

    static final Duration TRANSFER_TIMEOUT = Duration.ofSeconds(60);
    static final Duration LOADED_PING_GAP = Duration.ofMillis(300);

    private final MonitorConfig cfg;
    private final HttpClient client;
    private final ProbeActions actions;
    private final Clock clock;

    public SpeedTester(MonitorConfig cfg, ProbeActions actions, Clock clock) {
        this(cfg, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL).build(), actions, clock);
    }

    SpeedTester(MonitorConfig cfg, HttpClient client, ProbeActions actions, Clock clock) {
        this.cfg = cfg;
        this.client = client;
        this.actions = actions;
        this.clock = clock;
    }

    /** @param unloadedMs the idle latency to compare against (the latest round's average), NaN when unknown */
    public SpeedResult run(double unloadedMs) throws IOException, InterruptedException {
        Instant ts = clock.instant();
        List<Double> loaded = Collections.synchronizedList(new ArrayList<>());
        Thread pinger = startLoadedPinger(loaded);
        long downBytes;
        double downSeconds;
        try {
            long start = System.nanoTime();
            downBytes = download();
            downSeconds = (System.nanoTime() - start) / 1e9;
        } finally {
            pinger.interrupt();
            pinger.join(Duration.ofSeconds(2));
        }
        if (downBytes == 0) {
            throw new IOException("download returned no data");
        }
        long upStart = System.nanoTime();
        upload();
        double upSeconds = (System.nanoTime() - upStart) / 1e9;
        return new SpeedResult(ts, mbps(downBytes, downSeconds), mbps(cfg.speedUpBytes(), upSeconds), unloadedMs,
                median(loaded), downBytes, cfg.speedUpBytes());
    }

    private long download() throws IOException, InterruptedException {
        String url = cfg.speedDownUrl().endsWith("=") ? cfg.speedDownUrl() + cfg.speedDownBytes() : cfg.speedDownUrl();
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(TRANSFER_TIMEOUT)
                .header("User-Agent", "NetPackSys-monitor").GET().build();
        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (InputStream in = response.body()) {
            if (response.statusCode() / 100 != 2) {
                throw new IOException("download status " + response.statusCode());
            }
            byte[] chunk = new byte[64 * 1024];
            long total = 0;
            int n;
            while (total < cfg.speedDownBytes() && (n = in.read(chunk)) != -1) {
                total += n;
            }
            return Math.min(total, cfg.speedDownBytes());
        }
    }

    private void upload() throws IOException, InterruptedException {
        long size = cfg.speedUpBytes();
        HttpRequest.BodyPublisher zeros = HttpRequest.BodyPublishers.fromPublisher(
                HttpRequest.BodyPublishers.ofInputStream(() -> new ZeroStream(size)), size);
        HttpRequest request = HttpRequest.newBuilder(URI.create(cfg.speedUpUrl())).timeout(TRANSFER_TIMEOUT)
                .header("User-Agent", "NetPackSys-monitor").header("Content-Type", "application/octet-stream")
                .POST(zeros).build();
        HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
        if (response.statusCode() / 100 != 2) {
            throw new IOException("upload status " + response.statusCode());
        }
    }

    private Thread startLoadedPinger(List<Double> out) {
        Optional<InetAddress> target = cfg.externalTargets().isEmpty()
                ? Optional.empty() : actions.resolve(cfg.externalTargets().get(0));
        return Thread.ofVirtual().name("nps-monitor-loaded-ping").start(() -> {
            if (target.isEmpty()) {
                return;
            }
            while (!Thread.currentThread().isInterrupted()) {
                OptionalDouble rtt = actions.icmpRtt(target.get(), cfg.timeoutMs());
                rtt.ifPresent(out::add);
                try {
                    Thread.sleep(LOADED_PING_GAP);
                } catch (InterruptedException e) {
                    return;   // the transfer finished
                }
            }
        });
    }

    static double mbps(long bytes, double seconds) {
        return seconds <= 0 ? Double.NaN : bytes * 8 / seconds / 1e6;
    }

    static double median(List<Double> values) {
        List<Double> sorted;
        synchronized (values) {
            sorted = new ArrayList<>(values);
        }
        if (sorted.isEmpty()) {
            return Double.NaN;
        }
        Collections.sort(sorted);
        int mid = sorted.size() / 2;
        return sorted.size() % 2 == 1 ? sorted.get(mid) : (sorted.get(mid - 1) + sorted.get(mid)) / 2;
    }

    /** {@code size} zero bytes, generated as they are read. */
    private static final class ZeroStream extends InputStream {
        private long remaining;

        ZeroStream(long size) {
            this.remaining = size;
        }

        @Override
        public int read() {
            if (remaining <= 0) {
                return -1;
            }
            remaining--;
            return 0;
        }

        @Override
        public int read(byte[] b, int off, int len) {
            if (remaining <= 0) {
                return -1;
            }
            int n = (int) Math.min(len, remaining);
            java.util.Arrays.fill(b, off, off + n, (byte) 0);
            remaining -= n;
            return n;
        }
    }
}
