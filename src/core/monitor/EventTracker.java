package core.monitor;

import core.monitor.MonitorEvent.Kind;
import core.monitor.MonitorEvent.Scope;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * T26: turns per-round findings into events with exact start and end times. An event opens on the first round with a
 * finding of its (kind, scope, target) and closes after {@link #CLOSE_AFTER_GOOD_ROUNDS} rounds in a row without one;
 * its end is the first of those good rounds. A single good round between bad ones does not split an event.
 */
final class EventTracker {

    static final int CLOSE_AFTER_GOOD_ROUNDS = 2;

    record Update(List<MonitorEvent> opened, List<MonitorEvent> changed, List<MonitorEvent> closed) {
    }

    private record Key(Kind kind, Scope scope, String target) {
    }

    private static final class State {
        MonitorEvent event;
        int goodRounds;
        Instant firstGood;

        State(MonitorEvent event) {
            this.event = event;
        }
    }

    private final Map<Key, State> open = new LinkedHashMap<>();

    Update apply(Instant ts, List<AnomalyDetector.Finding> findings) {
        List<MonitorEvent> opened = new ArrayList<>();
        List<MonitorEvent> changed = new ArrayList<>();
        List<MonitorEvent> closed = new ArrayList<>();
        Map<Key, AnomalyDetector.Finding> seen = new LinkedHashMap<>();
        for (AnomalyDetector.Finding f : findings) {
            seen.merge(new Key(f.kind(), f.scope(), f.target()), f, (a, b) -> a.value() >= b.value() ? a : b);
        }
        for (Map.Entry<Key, AnomalyDetector.Finding> e : seen.entrySet()) {
            AnomalyDetector.Finding f = e.getValue();
            State state = open.get(e.getKey());
            if (state == null) {
                MonitorEvent event = new MonitorEvent(UUID.randomUUID().toString(), f.kind(), f.scope(), f.target(),
                        ts, null, f.value(), f.detail());
                open.put(e.getKey(), new State(event));
                opened.add(event);
            } else {
                state.goodRounds = 0;
                state.firstGood = null;
                if (f.value() > state.event.worst()) {
                    state.event = state.event.withWorst(f.value(), f.detail());
                    changed.add(state.event);
                }
            }
        }
        for (Iterator<Map.Entry<Key, State>> it = open.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Key, State> e = it.next();
            if (seen.containsKey(e.getKey())) {
                continue;
            }
            State state = e.getValue();
            if (state.goodRounds++ == 0) {
                state.firstGood = ts;
            }
            if (state.goodRounds >= CLOSE_AFTER_GOOD_ROUNDS) {
                closed.add(state.event.closedAt(state.firstGood));
                it.remove();
            }
        }
        return new Update(opened, changed, closed);
    }

    /** Closes every open event at {@code end} (monitoring stopped); returns them. */
    List<MonitorEvent> closeAll(Instant end) {
        List<MonitorEvent> closed = new ArrayList<>();
        for (State state : open.values()) {
            closed.add(state.event.closedAt(state.firstGood != null ? state.firstGood : end));
        }
        open.clear();
        return closed;
    }

    List<MonitorEvent> openEvents() {
        return open.values().stream().map(s -> s.event).toList();
    }
}
