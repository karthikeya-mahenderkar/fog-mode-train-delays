package app.railbridge.backend.local;

import app.railbridge.backend.core.ConcurrentUpdateException;
import app.railbridge.backend.core.JourneyRecord;
import app.railbridge.backend.core.JourneyStore;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** A JourneyStore in memory, with the same version check as the DynamoDB one. */
public final class InMemoryJourneyStore implements JourneyStore {

    private final Map<String, JourneyRecord> items = new ConcurrentHashMap<>();

    @Override
    public Optional<JourneyRecord> find(String id) {
        return Optional.ofNullable(items.get(id));
    }

    @Override
    public synchronized JourneyRecord save(JourneyRecord r) {
        JourneyRecord current = items.get(r.id());
        long stored = current == null ? 0 : current.version();
        if (stored != r.version()) {
            throw new ConcurrentUpdateException(r.id());
        }
        JourneyRecord saved = r.withVersion(r.version() + 1);
        items.put(r.id(), saved);
        return saved;
    }
}
