package core.monitor;

import core.monitor.AnomalyDetector.Finding;
import core.monitor.MonitorEvent.Kind;
import core.monitor.MonitorEvent.Scope;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EventTrackerTest {

    private static final Instant T0 = Instant.parse("2026-12-17T10:00:00Z");

    private static Instant t(int minute) {
        return T0.plusSeconds(60L * minute);
    }

    private static Finding loss(double pct) {
        return new Finding(Kind.PACKET_LOSS, Scope.WAN, "1.1.1.1", pct, "Packet loss " + pct);
    }

    @Test
    void opensOnFirstFinding_closesAfterTwoGoodRounds_atFirstGoodRound() {
        EventTracker tracker = new EventTracker();

        EventTracker.Update u0 = tracker.apply(t(0), List.of(loss(20)));
        assertEquals(1, u0.opened().size());
        assertTrue(u0.opened().get(0).open());

        assertTrue(tracker.apply(t(1), List.of()).closed().isEmpty(), "one good round keeps it open");
        assertEquals(1, tracker.openEvents().size());

        EventTracker.Update u2 = tracker.apply(t(2), List.of());
        assertEquals(1, u2.closed().size());
        MonitorEvent closed = u2.closed().get(0);
        assertEquals(t(0), closed.startedAt());
        assertEquals(t(1), closed.endedAt());
        assertEquals(u0.opened().get(0).id(), closed.id());
        assertTrue(tracker.openEvents().isEmpty());
    }

    @Test
    void singleGoodRoundBetweenBadOnes_doesNotSplitTheEvent() {
        EventTracker tracker = new EventTracker();
        tracker.apply(t(0), List.of(loss(20)));
        tracker.apply(t(1), List.of());
        EventTracker.Update u = tracker.apply(t(2), List.of(loss(20)));

        assertTrue(u.opened().isEmpty());
        assertTrue(tracker.apply(t(3), List.of()).closed().isEmpty());
        assertEquals(t(3), tracker.apply(t(4), List.of()).closed().get(0).endedAt());
    }

    @Test
    void worseValue_updatesTheEvent() {
        EventTracker tracker = new EventTracker();
        tracker.apply(t(0), List.of(loss(20)));

        assertTrue(tracker.apply(t(1), List.of(loss(10))).changed().isEmpty());
        EventTracker.Update u = tracker.apply(t(2), List.of(loss(60)));
        assertEquals(60.0, u.changed().get(0).worst());
        assertEquals(t(0), u.changed().get(0).startedAt());
    }

    @Test
    void differentTargetsOrScopes_areSeparateEvents_andDuplicatesMerge() {
        EventTracker tracker = new EventTracker();
        EventTracker.Update u = tracker.apply(t(0), List.of(loss(20), loss(30),
                new Finding(Kind.PACKET_LOSS, Scope.WAN, "8.8.8.8", 20, "x"),
                new Finding(Kind.PACKET_LOSS, Scope.LAN, "1.1.1.1", 20, "x")));

        assertEquals(3, u.opened().size());
        assertEquals(30.0, u.opened().get(0).worst());
    }

    @Test
    void closeAll_endsOpenEvents() {
        EventTracker tracker = new EventTracker();
        tracker.apply(t(0), List.of(loss(20)));

        List<MonitorEvent> closed = tracker.closeAll(t(5));

        assertEquals(t(5), closed.get(0).endedAt());
        assertTrue(tracker.openEvents().isEmpty());
    }
}
