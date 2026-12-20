package fi.fogmode.engine;

import fi.fogmode.engine.model.Segment;

import java.time.Instant;
import java.util.Optional;

/** Everything one monitoring check produced. Persist {@code tracker}; send {@code alert} if present. */
public record CheckResult(
        Instant checkedAt,
        Assessment assessment,
        TrackerState tracker,
        Optional<Segment> alternative,
        Optional<Alert> alert) {
}
