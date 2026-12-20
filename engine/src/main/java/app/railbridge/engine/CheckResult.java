package app.railbridge.engine;

import app.railbridge.engine.model.Segment;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Everything one monitoring check produced. Persist {@code tracker}; send {@code alert} if present.
 *
 * @param alternatives the next trains the passenger can still catch from the transfer station,
 *                     earliest first (empty while the connection is SAFE)
 */
public record CheckResult(
        Instant checkedAt,
        Assessment assessment,
        TrackerState tracker,
        List<Segment> alternatives,
        Optional<Alert> alert) {

    public CheckResult {
        alternatives = List.copyOf(alternatives);
    }

    /** The earliest catchable train, if any. */
    public Optional<Segment> alternative() {
        return alternatives.stream().findFirst();
    }
}
