package app.railbridge.backend.lambda;

import app.railbridge.backend.core.JourneyRecord;
import app.railbridge.backend.core.LastCheck;
import app.railbridge.backend.core.TripPlan;
import app.railbridge.engine.model.Journey;

import java.time.Instant;
import java.util.List;

/**
 * What the API returns about a journey. Times are ISO-8601 UTC; the page shows them in the
 * country's time ({@code timeZone}), and Finnish trips also in IST.
 *
 *
 * @param now       the server's clock, so the page can count down correctly even if the phone's
 *                  clock is off (or, in the local replay demo, the server's clock is simulated)
 * @param clockRate how fast the server's clock runs: 1 normally, more in the fast replay demo
 */
public record JourneyView(
        String id,
        String country,
        String timeZone,
        String dataSource,
        String status,
        String message,
        Instant now,
        double clockRate,
        Trip trip,
        Instant monitorFrom,
        Instant monitorUntil,
        Check lastCheck,
        List<Event> history) {

    /** One line of the "what changed" feed. */
    public record Event(Instant at, String state, Integer chancePercent, long minutesToChange, Instant leg1Eta) {
    }

    public record Leg(String train, int number, String date, String from, String to,
                      Instant departure, Instant arrival) {
    }

    /**
     * @param changeMinutes the passenger's chosen change time, or null (station minimum + extra)
     * @param travellerType who is travelling, e.g. LUGGAGE
     */
    public record Trip(String origin, String transfer, String destination, long extraChangeMinutes,
                       Integer changeMinutes, String travellerType, String travellerLabel,
                       Leg leg1, Leg leg2) {
    }

    public record Check(Instant checkedAt, String state, String rawState, long minutesToChange,
                        Instant leg1Eta, String leg1EtaQuality, String leg1Track,
                        Instant leg2Departure, String leg2Track, boolean leg2Departed,
                        long minimumChangeMinutes, long plannedChangeMinutes,
                        String alternative, Instant alternativeDeparture, List<NextTrain> nextTrains,
                        Integer chancePercent, String weather, long weatherExtraMinutes,
                        String note) {
    }

    public record NextTrain(String train, Instant departure, String track, Instant arrival, Integer number, String date) {
    }

    static JourneyView of(JourneyRecord r, Instant now, double clockRate) {
        Journey j = r.journey();
        TripPlan p = r.plan();
        Trip trip = new Trip(j.origin(), j.transfer(), j.destination(), j.extraChangeTime().toMinutes(),
                j.changeTime() == null ? null : (int) j.changeTime().toMinutes(),
                r.travellerType().name(), r.travellerType().label(),
                new Leg(p.leg1Label(), j.leg1Train(), j.leg1Date().toString(), j.origin(), j.transfer(),
                        p.leg1Departure(), p.leg1Arrival()),
                new Leg(p.leg2Label(), j.leg2Train(), j.leg2Date().toString(), j.transfer(), j.destination(),
                        p.leg2Departure(), p.leg2Arrival()));
        return new JourneyView(r.id(), r.country().name(), r.country().zone().getId(), r.country().source(),
                r.status().name(), message(r),
                now, clockRate, trip, r.monitorFrom(), r.monitorUntil(), check(r.lastCheck()),
                r.history().stream().map(e -> new Event(e.at(), name(e.state()), e.chancePercent(), e.minutesToChange(),
                        e.leg1Eta())).toList());
    }

    private static String message(JourneyRecord r) {
        return switch (r.status()) {
            case ACTIVE -> r.country().checkEveryMinute()
                    ? "We're watching your connection. Keep this page open: it updates every minute."
                    : "We're watching your connection. To save live-data calls we check every 15 minutes, "
                      + "then every 5 minutes in the last 45 minutes before you arrive.";
            case FINISHED -> "This trip is over; we've stopped watching it.";
            case STOPPED -> "You stopped watching this trip.";
        };
    }

    static Check check(LastCheck c) {
        if (c == null) {
            return null;
        }
        return new Check(c.checkedAt(), name(c.state()), name(c.rawState()), c.minutesToChange(),
                c.leg1Eta(), c.leg1EtaQuality(), c.leg1Track(), c.leg2Departure(), c.leg2Track(), c.leg2Departed(),
                c.minimumChangeMinutes(), c.plannedChangeMinutes(), c.alternative(), c.alternativeDeparture(),
                c.nextTrains().stream().map(n -> new NextTrain(n.train(), n.departure(), n.track(), n.arrival(), n.number(), n.date())).toList(),
                c.chancePercent(), c.weather(), c.weatherExtraMinutes(), c.note());
    }


    private static String name(Enum<?> e) {
        return e == null ? null : e.name();
    }
}
