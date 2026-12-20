package fi.fogmode.engine;

import fi.fogmode.engine.model.Journey;
import fi.fogmode.engine.model.Segment;
import fi.fogmode.engine.model.TrainStatus;
import fi.fogmode.engine.policy.TransferTimePolicy;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** Picks the earliest train the passenger can still catch from the transfer station. */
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
        return candidates.stream()
                .filter(t -> t.number() != journey.leg2Train() && !t.cancelled())
                .flatMap(t -> t.segment(journey.transfer(), journey.destination()).stream())
                .filter(s -> !s.departure().cancelled() && s.departure().actual() == null)
                .filter(s -> {
                    Instant earliest = readyAt.plus(transferPolicy.transferTime(
                            journey.transfer(), arrivalTrack, s.departure().track())).plus(journey.extraChangeTime());
                    return !s.departure().best().isBefore(earliest);
                })
                .min(Comparator.comparing(s -> s.departure().best()));
    }
}
