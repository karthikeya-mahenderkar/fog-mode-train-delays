package app.railbridge.backend.core;

import app.railbridge.engine.model.RiskState;

import java.time.Instant;
import java.util.List;

/**
 * A summary of the latest check, kept so the status page can show it (and count down to leg 2)
 * without calling Digitraffic again.
 *
 * @param state                the state shown to the passenger (after hysteresis)
 * @param rawState             what this single check said, before hysteresis
 * @param minutesToChange      leg-2 departure minus leg-1 ETA, in whole minutes (can be negative)
 * @param leg1EtaQuality       ACTUAL, LIVE_ESTIMATE or SCHEDULE_ONLY
 * @param minimumChangeMinutes about how long the change itself takes (~3 min + personal extra)
 * @param plannedChangeMinutes what we plan for (minimum + platform allowance)
 * @param nextTrains           trains you can still catch from the transfer station, earliest first
 *                             (empty while the connection is fine)
 * @param chancePercent        estimated chance of making the connection (0–100), or null
 * @param weather              weather at the transfer station, e.g. "-14°C, heavy snow", or null
 * @param weatherExtraMinutes  extra minutes planned for that weather (0 normally)
 * @param note                 why the check could not run, or null
 */
public record LastCheck(
        Instant checkedAt,
        RiskState state,
        RiskState rawState,
        long minutesToChange,
        Instant leg1Eta,
        String leg1EtaQuality,
        String leg1Track,
        Instant leg2Departure,
        String leg2Track,
        boolean leg2Departed,
        long minimumChangeMinutes,
        long plannedChangeMinutes,
        List<NextTrain> nextTrains,
        Integer chancePercent,
        String weather,
        long weatherExtraMinutes,
        String note) {

    /** One train the passenger can take instead of leg 2. */
    /**
     * @param number the train number and {@code date} its run date, so the page can switch the
     *               journey to it ("Watch this instead"); null for checks saved before they were kept
     */
    public record NextTrain(String train, Instant departure, String track, Instant arrival, Integer number, String date) {

        public NextTrain(String train, Instant departure, String track, Instant arrival) {
            this(train, departure, track, arrival, null, null);
        }
    }

    public LastCheck {
        nextTrains = nextTrains == null ? List.of() : List.copyOf(nextTrains);
    }

    /** The earliest next train ("E 8577"), or null. */
    public String alternative() {
        return nextTrains.isEmpty() ? null : nextTrains.get(0).train();
    }

    /** When the earliest next train leaves, or null. */
    public Instant alternativeDeparture() {
        return nextTrains.isEmpty() ? null : nextTrains.get(0).departure();
    }

    /** A check that could not run: keep the last known numbers, say why. */
    public static LastCheck failed(LastCheck p, RiskState confirmed, Instant at, String note) {
        if (p == null) {
            return new LastCheck(at, confirmed, null, 0, null, null, null, null, null, false, 0, 0,
                    List.of(), null, null, 0, note);
        }
        return new LastCheck(at, p.state(), p.rawState(), p.minutesToChange(), p.leg1Eta(), p.leg1EtaQuality(),
                p.leg1Track(), p.leg2Departure(), p.leg2Track(), p.leg2Departed(), p.minimumChangeMinutes(),
                p.plannedChangeMinutes(), p.nextTrains(), p.chancePercent(), p.weather(), p.weatherExtraMinutes(), note);
    }
}
