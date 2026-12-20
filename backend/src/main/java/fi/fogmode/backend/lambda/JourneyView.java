package fi.fogmode.backend.lambda;

import fi.fogmode.backend.core.JourneyRecord;
import fi.fogmode.backend.core.LastCheck;
import fi.fogmode.backend.core.TripPlan;
import fi.fogmode.engine.model.Journey;

import java.time.Instant;

/**
 * What the API returns about a journey. Times are ISO-8601 UTC; the page shows them in Helsinki
 * and IST time.
 *
 * <p>The email is masked ("pa***@example.com"): the journey id is the only "password", so the
 * response must not give the address to whoever holds the link.
 *
 * @param now       the server's clock, so the page can count down correctly even if the phone's
 *                  clock is off (or, in the local replay demo, the server's clock is simulated)
 * @param clockRate how fast the server's clock runs: 1 normally, more in the fast replay demo
 */
public record JourneyView(
        String id,
        String status,
        String email,
        boolean emailConfirmed,
        String message,
        Instant now,
        double clockRate,
        Trip trip,
        Instant monitorFrom,
        Instant monitorUntil,
        Check lastCheck) {

    public record Leg(String train, int number, String date, String from, String to,
                      Instant departure, Instant arrival) {
    }

    public record Trip(String origin, String transfer, String destination, long extraChangeMinutes,
                       Leg leg1, Leg leg2) {
    }

    public record Check(Instant checkedAt, String state, String rawState, long minutesToChange,
                        Instant leg1Eta, String leg1EtaQuality, String leg1Track,
                        Instant leg2Departure, String leg2Track, boolean leg2Departed,
                        long minimumChangeMinutes, long plannedChangeMinutes,
                        String alternative, Instant alternativeDeparture,
                        String lastAlertSubject, String note) {
    }

    static JourneyView of(JourneyRecord r, Instant now, double clockRate) {
        Journey j = r.journey();
        TripPlan p = r.plan();
        Trip trip = new Trip(j.origin(), j.transfer(), j.destination(), j.extraChangeTime().toMinutes(),
                new Leg(p.leg1Label(), j.leg1Train(), j.leg1Date().toString(), j.origin(), j.transfer(),
                        p.leg1Departure(), p.leg1Arrival()),
                new Leg(p.leg2Label(), j.leg2Train(), j.leg2Date().toString(), j.transfer(), j.destination(),
                        p.leg2Departure(), p.leg2Arrival()));
        return new JourneyView(r.id(), r.status().name(), mask(r.email()), r.emailConfirmed(), message(r),
                now, clockRate, trip, r.monitorFrom(), r.monitorUntil(), check(r.lastCheck()));
    }

    private static String message(JourneyRecord r) {
        return switch (r.status()) {
            case ACTIVE -> r.emailConfirmed()
                    ? "We're watching your connection and will email you if it changes."
                    : "Check your inbox (and spam folder) for an email from AWS Notifications and click "
                      + "\"Confirm subscription\". Until then we can't send you alerts. The link expires in 3 days.";
            case FINISHED -> "This trip is over; we've stopped watching it.";
            case STOPPED -> "You stopped watching this trip.";
        };
    }

    private static Check check(LastCheck c) {
        if (c == null) {
            return null;
        }
        return new Check(c.checkedAt(), name(c.state()), name(c.rawState()), c.minutesToChange(),
                c.leg1Eta(), c.leg1EtaQuality(), c.leg1Track(), c.leg2Departure(), c.leg2Track(), c.leg2Departed(),
                c.minimumChangeMinutes(), c.plannedChangeMinutes(), c.alternative(), c.alternativeDeparture(),
                c.lastAlertSubject(), c.note());
    }

    static String mask(String email) {
        int at = email.indexOf('@');
        String local = email.substring(0, at);
        String shown = local.length() <= 2 ? local.substring(0, 1) : local.substring(0, 2);
        return shown + "***" + email.substring(at);
    }

    private static String name(Enum<?> e) {
        return e == null ? null : e.name();
    }
}
