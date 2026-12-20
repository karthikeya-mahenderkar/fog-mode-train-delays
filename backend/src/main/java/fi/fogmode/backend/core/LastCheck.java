package fi.fogmode.backend.core;

import fi.fogmode.engine.model.RiskState;

import java.time.Instant;

/**
 * A summary of the latest check, kept so the status page can show it (and count down to leg 2)
 * without calling Digitraffic again.
 *
 * @param state                the state the passenger has been told (or would be, once the email is confirmed)
 * @param rawState             what this single check said, before hysteresis
 * @param minutesToChange      leg-2 departure minus leg-1 ETA, in whole minutes (can be negative)
 * @param leg1EtaQuality       ACTUAL, LIVE_ESTIMATE or SCHEDULE_ONLY
 * @param minimumChangeMinutes about how long the change itself takes (~3 min + personal extra)
 * @param plannedChangeMinutes what we plan for (minimum + platform allowance)
 * @param alternative          the suggested next train ("E 8577"), or null
 * @param note                 why the check could not run or was held back, or null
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
        String alternative,
        Instant alternativeDeparture,
        String lastAlertSubject,
        String note) {

    /** A check that could not run: keep the last known numbers, say why. */
    public static LastCheck failed(LastCheck p, RiskState confirmed, Instant at, String note) {
        if (p == null) {
            return new LastCheck(at, confirmed, null, 0, null, null, null, null, null, false, 0, 0,
                    null, null, null, note);
        }
        return new LastCheck(at, p.state(), p.rawState(), p.minutesToChange(), p.leg1Eta(), p.leg1EtaQuality(),
                p.leg1Track(), p.leg2Departure(), p.leg2Track(), p.leg2Departed(), p.minimumChangeMinutes(),
                p.plannedChangeMinutes(), p.alternative(), p.alternativeDeparture(), p.lastAlertSubject(), note);
    }
}
