package fi.fogmode.backend.core;

import fi.fogmode.engine.Alert;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** In-memory stand-ins for DynamoDB, SNS and EventBridge Scheduler. */
public final class Fakes {

    private Fakes() {
    }

    /** Behaves like the DynamoDB store, including the version check. */
    public static final class Store implements JourneyStore {
        public final Map<String, JourneyRecord> items = new HashMap<>();
        public boolean failNextSave;

        @Override
        public Optional<JourneyRecord> find(String id) {
            return Optional.ofNullable(items.get(id));
        }

        @Override
        public JourneyRecord save(JourneyRecord r) {
            JourneyRecord current = items.get(r.id());
            long storedVersion = current == null ? 0 : current.version();
            if (failNextSave || storedVersion != r.version()) {
                failNextSave = false;
                throw new ConcurrentUpdateException(r.id());
            }
            JourneyRecord saved = r.withVersion(r.version() + 1);
            items.put(r.id(), saved);
            return saved;
        }
    }

    public record Sent(String email, Alert alert) {
    }

    public static final class Notifier implements fi.fogmode.backend.core.Notifier {
        public final Set<String> confirmedEmails = new HashSet<>();
        public final List<String> subscribed = new ArrayList<>();
        public final List<Sent> sent = new ArrayList<>();
        public int confirmationChecks;

        @Override
        public String subscribe(String email) {
            subscribed.add(email);
            return "sub:" + email;
        }

        @Override
        public boolean isConfirmed(String subscriptionId) {
            confirmationChecks++;
            return confirmedEmails.contains(subscriptionId.substring("sub:".length()));
        }

        @Override
        public void send(String email, Alert alert) {
            sent.add(new Sent(email, alert));
        }
    }

    public record Schedule(Instant from, Instant until) {
    }

    public static final class Scheduler implements CheckScheduler {
        public final Map<String, Schedule> schedules = new HashMap<>();
        public final List<String> cancelled = new ArrayList<>();

        @Override
        public void schedule(String journeyId, Instant from, Instant until) {
            schedules.put(journeyId, new Schedule(from, until));
        }

        @Override
        public void cancel(String journeyId) {
            schedules.remove(journeyId);
            cancelled.add(journeyId);
        }
    }
}
