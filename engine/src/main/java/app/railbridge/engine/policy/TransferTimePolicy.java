package app.railbridge.engine.policy;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * How long a passenger needs to change trains at a station. There are two numbers:
 *
 * <ul>
 *   <li><b>Minimum</b> ({@link #minimumTime}): the station's base time, e.g. about 3 minutes.
 *       Arriving with less time than this means the connection is (most likely) missed.</li>
 *   <li><b>Recommended</b> ({@link #transferTime}): the minimum plus a platform allowance. If a
 *       measured time exists for the exact platform pair (e.g. Pasila 7 → 3) it is used; otherwise
 *       a generic penalty when platforms differ, or a bigger one when a platform is not known yet.
 *       Arriving with less time than this makes the connection tight (AT_RISK), not missed.</li>
 * </ul>
 *
 * Both are approximate: real times vary from person to person and station to station. The
 * passenger's own extra time (slow pace, luggage) is added by the caller, see
 * {@link app.railbridge.engine.model.Journey#extraChangeTime()}.
 */
public final class TransferTimePolicy {

    /** A measured change between two platforms at one station. */
    public record PlatformPair(String station, String fromTrack, String toTrack) {
    }

    private final Map<String, Duration> baseByStation;
    private final Duration defaultBase;
    private final Duration differentPlatformPenalty;
    private final Duration unknownPlatformPenalty;
    private final Map<PlatformPair, Duration> measuredPairs;

    public TransferTimePolicy(Map<String, Duration> baseByStation, Duration defaultBase,
                              Duration differentPlatformPenalty, Duration unknownPlatformPenalty) {
        this(baseByStation, defaultBase, differentPlatformPenalty, unknownPlatformPenalty, Map.of());
    }

    public TransferTimePolicy(Map<String, Duration> baseByStation, Duration defaultBase,
                              Duration differentPlatformPenalty, Duration unknownPlatformPenalty,
                              Map<PlatformPair, Duration> measuredPairs) {
        this.baseByStation = Map.copyOf(baseByStation);
        this.defaultBase = Objects.requireNonNull(defaultBase);
        this.differentPlatformPenalty = Objects.requireNonNull(differentPlatformPenalty);
        this.unknownPlatformPenalty = Objects.requireNonNull(unknownPlatformPenalty);
        this.measuredPairs = Map.copyOf(measuredPairs);
    }

    /**
     * Starting constants (assumptions, not measured): tune per station as real data comes in.
     * No platform pairs are measured yet, so the generic platform penalty applies everywhere.
     */
    public static TransferTimePolicy defaults() {
        return new TransferTimePolicy(
                Map.of(
                        "HKI", Duration.ofMinutes(5),   // Helsinki terminus: long platforms
                        "TPE", Duration.ofMinutes(4)),  // Tampere: underpass between platforms
                Duration.ofMinutes(3),
                Duration.ofMinutes(2),
                Duration.ofMinutes(4));
    }

    /**
     * Returns a copy that also knows the measured time for one platform pair, e.g.
     * {@code withMeasuredPair("PSL", "7", "3", Duration.ofMinutes(4))}. The time is the whole
     * recommended change time for that pair; it is never allowed below the station minimum.
     */
    public TransferTimePolicy withMeasuredPair(String station, String fromTrack, String toTrack, Duration total) {
        Map<PlatformPair, Duration> pairs = new HashMap<>(measuredPairs);
        pairs.put(new PlatformPair(station, fromTrack, toTrack), total);
        return new TransferTimePolicy(baseByStation, defaultBase, differentPlatformPenalty, unknownPlatformPenalty, pairs);
    }

    /**
     * This passenger's minimum: the change time they chose, or else the station's minimum plus
     * their extra time.
     */
    public Duration minimumFor(app.railbridge.engine.model.Journey j) {
        return j.changeTime() != null ? j.changeTime() : minimumTime(j.transfer()).plus(j.extraChangeTime());
    }

    /** This passenger's planned change time: their minimum plus the platform allowance. */
    public Duration transferFor(app.railbridge.engine.model.Journey j, String arrivalTrack, String departureTrack) {
        Duration allowance = transferTime(j.transfer(), arrivalTrack, departureTrack).minus(minimumTime(j.transfer()));
        return minimumFor(j).plus(allowance);
    }

    /** The least time anyone can realistically change trains here (no platform allowance). */
    public Duration minimumTime(String station) {
        return baseByStation.getOrDefault(station, defaultBase);
    }

    /**
     * Recommended change time: minimum + platform allowance.
     *
     * @param arrivalTrack   track the passenger arrives on, or null if unknown
     * @param departureTrack track the next train leaves from, or null if unknown
     */
    public Duration transferTime(String station, String arrivalTrack, String departureTrack) {
        Duration base = minimumTime(station);
        if (arrivalTrack == null || departureTrack == null) {
            return base.plus(unknownPlatformPenalty);
        }
        Duration measured = measuredPairs.get(new PlatformPair(station, arrivalTrack, departureTrack));
        if (measured != null) {
            return measured.compareTo(base) >= 0 ? measured : base;
        }
        if (!arrivalTrack.equals(departureTrack)) {
            return base.plus(differentPlatformPenalty);
        }
        return base;
    }
}
