package core.monitor;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * T26: runs a round every {@code interval_seconds} on one daemon thread: probe → detect → track events → store, and
 * a path snapshot (on its own thread) when a WAN event opens. A failed round is counted and skipped; the thread
 * never dies. Rows past {@code retention_days} are purged at the first round and then once a day.
 */
final class MonitorScheduler {

    static final int BASELINE_ROUNDS = 30;
    static final int BASELINE_MIN_ROUNDS = 5;
    static final int GATEWAY_REFRESH_ROUNDS = 10;
    static final Duration PURGE_EVERY = Duration.ofDays(1);
    private static final Set<MonitorEvent.Kind> SNAPSHOT_KINDS = EnumSet.of(MonitorEvent.Kind.OUTAGE,
            MonitorEvent.Kind.PACKET_LOSS, MonitorEvent.Kind.LATENCY_SPIKE, MonitorEvent.Kind.HIGH_JITTER);

    private final MonitorConfig cfg;
    private final RoundProber prober;
    private final AnomalyDetector detector;
    private final SqliteMonitorStore store;
    private final GatewayLocator gateways;
    private final PathSnapshotter snapshotter;
    private final Clock clock;
    private final Executor snapshotExecutor;

    private final EventTracker tracker = new EventTracker();
    private final Map<String, Deque<Double>> baselines = new HashMap<>();
    private final Map<String, Instant> lastSnapshot = new HashMap<>();
    private final AtomicBoolean snapshotRunning = new AtomicBoolean();
    private final AtomicInteger failedRounds = new AtomicInteger();
    private final AtomicInteger completedRounds = new AtomicInteger();

    private volatile ProbeRound latestRound;
    private volatile String gateway;
    private int roundsSinceGatewayLookup;
    private Instant lastPurge;
    private ScheduledExecutorService scheduler;

    MonitorScheduler(MonitorConfig cfg, RoundProber prober, AnomalyDetector detector, SqliteMonitorStore store,
                     GatewayLocator gateways, PathSnapshotter snapshotter, Clock clock, Executor snapshotExecutor) {
        this.cfg = cfg;
        this.prober = prober;
        this.detector = detector;
        this.store = store;
        this.gateways = gateways;
        this.snapshotter = snapshotter;
        this.clock = clock;
        this.snapshotExecutor = snapshotExecutor;
    }

    synchronized void start() {
        if (scheduler != null) {
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "nps-network-monitor");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
        scheduler.scheduleWithFixedDelay(this::safeRound, 0, cfg.intervalSeconds(), TimeUnit.SECONDS);
    }

    /** Stops the rounds (waiting briefly for one in progress) and closes the open events now. */
    void stop() {
        ScheduledExecutorService s;
        synchronized (this) {
            s = scheduler;
            scheduler = null;
        }
        if (s == null) {
            return;
        }
        s.shutdownNow();
        try {
            s.awaitTermination(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        List<MonitorEvent> closed;
        synchronized (tracker) {
            closed = tracker.closeAll(clock.instant());
        }
        for (MonitorEvent e : closed) {
            try {
                store.upsertEvent(e);
            } catch (SQLException ex) {
                failedRounds.incrementAndGet();
            }
        }
    }

    synchronized boolean running() {
        return scheduler != null;
    }

    /** One round; a failure is counted and skipped so the scheduler thread keeps running. */
    void safeRound() {
        try {
            runRound();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (SQLException | RuntimeException e) {
            failedRounds.incrementAndGet();   // skipped; the next round runs as usual
        }
    }

    /** One full round. Package-private so tests drive rounds without the timer. */
    void runRound() throws InterruptedException, SQLException {
        Instant now = clock.instant();
        purgeIfDue(now);
        if (gateway == null || ++roundsSinceGatewayLookup >= GATEWAY_REFRESH_ROUNDS) {
            gateway = gateways.locate(cfg.gateway()).orElse(null);
            roundsSinceGatewayLookup = 0;
        }
        ProbeRound round = prober.probe(now, gateway);
        List<AnomalyDetector.Finding> findings = detector.detect(round, baselineSnapshot());
        EventTracker.Update update;
        synchronized (tracker) {
            update = tracker.apply(now, findings);
        }
        store.insertRound(round);
        for (List<MonitorEvent> events : List.of(update.opened(), update.changed(), update.closed())) {
            for (MonitorEvent e : events) {
                store.upsertEvent(e);
            }
        }
        updateBaselines(round, findings);
        latestRound = round;
        completedRounds.incrementAndGet();
        for (MonitorEvent e : update.opened()) {
            maybeSnapshot(e, now);
        }
    }

    /** Stores a manual speed test; a result below the subscribed speed is stored as an instant SLA event. */
    void recordSpeed(SpeedTester.SpeedResult result) throws SQLException {
        store.insertSpeed(result);
        for (AnomalyDetector.Finding f : detector.speedFindings(result)) {
            store.upsertEvent(new MonitorEvent(java.util.UUID.randomUUID().toString(), f.kind(), f.scope(), f.target(),
                    result.ts(), result.ts(), f.value(), f.detail()));
        }
    }

    private void purgeIfDue(Instant now) throws SQLException {
        if (lastPurge == null || !now.isBefore(lastPurge.plus(PURGE_EVERY))) {
            store.purgeOlderThan(now.minus(Duration.ofDays(cfg.retentionDays())));
            lastPurge = now;
        }
    }

    /** The median normal RTT per target, once it has {@link #BASELINE_MIN_ROUNDS} clean rounds. */
    private Map<String, Double> baselineSnapshot() {
        Map<String, Double> out = new HashMap<>();
        synchronized (baselines) {
            for (Map.Entry<String, Deque<Double>> e : baselines.entrySet()) {
                if (e.getValue().size() >= BASELINE_MIN_ROUNDS) {
                    out.put(e.getKey(), SpeedTester.median(new ArrayList<>(e.getValue())));
                }
            }
        }
        return out;
    }

    /** Only rounds without a finding for a target feed its baseline, so an outage does not become "normal". */
    private void updateBaselines(ProbeRound round, List<AnomalyDetector.Finding> findings) {
        Set<String> flagged = new HashSet<>();
        boolean allFlagged = false;
        for (AnomalyDetector.Finding f : findings) {
            flagged.add(f.target());
            allFlagged |= MonitorEvent.ALL_TARGETS.equals(f.target()) || f.scope() == MonitorEvent.Scope.LAN;
        }
        if (allFlagged) {
            return;
        }
        synchronized (baselines) {
            for (ProbeRound.TargetSample t : round.targets()) {
                if (flagged.contains(t.target()) || Double.isNaN(t.avgMs())) {
                    continue;
                }
                Deque<Double> q = baselines.computeIfAbsent(t.target(), k -> new ArrayDeque<>());
                q.addLast(t.avgMs());
                while (q.size() > BASELINE_ROUNDS) {
                    q.removeFirst();
                }
            }
        }
    }

    private void maybeSnapshot(MonitorEvent e, Instant now) {
        if (e.scope() != MonitorEvent.Scope.WAN || !SNAPSHOT_KINDS.contains(e.kind())) {
            return;
        }
        String target = MonitorEvent.ALL_TARGETS.equals(e.target())
                ? (cfg.externalTargets().isEmpty() ? null : cfg.externalTargets().get(0)) : e.target();
        if (target == null) {
            return;
        }
        Instant last = lastSnapshot.get(target);
        if (last != null && now.isBefore(last.plus(Duration.ofMinutes(cfg.traceCooldownMinutes())))) {
            return;
        }
        if (!snapshotRunning.compareAndSet(false, true)) {
            return;   // one traceroute at a time
        }
        lastSnapshot.put(target, now);
        snapshotExecutor.execute(() -> {
            try {
                List<PathSnapshotter.HopStat> hops = snapshotter.snapshot(target);
                if (!hops.isEmpty()) {
                    store.insertSnapshot(new SqliteMonitorStore.PathSnapshot(e.id(), now, target, hops));
                }
            } catch (SQLException | RuntimeException ex) {
                failedRounds.incrementAndGet();
            } finally {
                snapshotRunning.set(false);
            }
        });
    }

    ProbeRound latestRound() {
        return latestRound;
    }

    String gateway() {
        return gateway;
    }

    List<MonitorEvent> openEvents() {
        synchronized (tracker) {
            return tracker.openEvents();
        }
    }

    int failedRounds() {
        return failedRounds.get();
    }

    int completedRounds() {
        return completedRounds.get();
    }
}
