package app.railbridge.backend.local;

import app.railbridge.backend.core.CheckScheduler;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** EventBridge Scheduler in miniature: a "rate(1 minute)" per journey, run by {@link #runDue}. */
public final class LocalScheduler implements CheckScheduler {

    private static final Duration RATE = Duration.ofMinutes(1);

    private static final class Entry {
        Instant next;
        final Instant until;

        Entry(Instant next, Instant until) {
            this.next = next;
            this.until = until;
        }
    }

    private final Map<String, Entry> schedules = new ConcurrentHashMap<>();

    @Override
    public void schedule(String journeyId, Instant from, Instant until) {
        schedules.put(journeyId, new Entry(from, until));
    }

    @Override
    public void cancel(String journeyId) {
        schedules.remove(journeyId);
    }

    public boolean isEmpty() {
        return schedules.isEmpty();
    }

    /** Runs every check that is due at {@code now}; at most one per journey per call. */
    public void runDue(Instant now, Consumer<String> check) {
        List<String> due = new ArrayList<>();
        schedules.forEach((id, e) -> {
            if (now.isAfter(e.until)) {
                schedules.remove(id); // ActionAfterCompletion: DELETE
            } else if (!now.isBefore(e.next)) {
                due.add(id);
                // like the real scheduler, don't replay missed minutes: next one is a minute from now
                e.next = e.next.plus(RATE).isAfter(now) ? e.next.plus(RATE) : now.plus(RATE);
            }
        });
        due.forEach(check);
    }
}
