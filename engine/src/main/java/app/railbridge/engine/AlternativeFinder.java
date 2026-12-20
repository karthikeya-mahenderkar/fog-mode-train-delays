package app.railbridge.engine;

import app.railbridge.engine.model.Journey;
import app.railbridge.engine.model.Segment;
import app.railbridge.engine.model.TrainStatus;
import app.railbridge.engine.policy.TransferTimePolicy;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** Picks the earliest trains the passenger can still catch from the transfer station. */
public final class AlternativeFinder {

    private final TransferTimePolicy transferPolicy;

    public AlternativeFinder(TransferTimePolicy transferPolicy) {
        this.transferPolicy = transferPolicy;
    }

    /**
     * @param readyAt        when the passenger is on the transfer platform at the earliest
     *                       (leg-1 ETA plus the staleness margin)
     * @param arrivalTrack   where leg 1 arrives, or null if unknown
     */
    public Optional<Segment> findNext(Journey journey, List<TrainStatus> candidates,
                                      Instant readyAt, String arrivalTrack) {
        return findNext(journey, candidates, readyAt, arrivalTrack, 1).stream().findFirst();
    }

    /** Up to {@code limit} catchable trains, earliest first. */
    public List<Segment> findNext(Journey journey, List<TrainStatus> candidates,
                                  Instant readyAt, String arrivalTrack, int limit) {
        return candidates.stream()
                .filter(t -> t.number() != journey.leg2Train() && !t.cancelled())
                .flatMap(t -> t.segment(journey.transfer(), journey.destination()).stream())
                .filter(s -> !s.departure().cancelled() && s.departure().actual() == null)
                .filter(s -> {
                    Instant earliest = readyAt.plus(transferPolicy.transferFor(
                            journey, arrivalTrack, s.departure().track()));
                    return !s.departure().best().isBefore(earliest);
                })
                .sorted(Comparator.comparing(s -> s.departure().best()))
                .limit(limit)
                .toList();
    }
}
