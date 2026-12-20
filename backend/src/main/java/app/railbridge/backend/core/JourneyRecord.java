package app.railbridge.backend.core;

import app.railbridge.engine.TrackerState;
import app.railbridge.engine.model.Journey;

import java.time.Instant;
import java.util.Objects;

/**
 * Everything stored about one registered journey (one DynamoDB item).
 *
 * @param country         which railway (FI or IN)
 * @param plan            train names and timetabled times, as at registration
 * @param travellerType   who is travelling (it suggested the change time)
 * @param monitorFrom     first scheduled check
 * @param monitorUntil    last scheduled check; a safety stop if leg 2 never reports leaving
 * @param lastCheck       null until the first check has run
 * @param version         optimistic lock: a save only succeeds if nobody saved in between
 * @param history         the "what changed" feed, oldest first (see {@link HistoryEvent})
 */
public record JourneyRecord(
        String id,
        Country country,
        Journey journey,
        TripPlan plan,
        TravellerType travellerType,
        JourneyStatus status,
        TrackerState tracker,
        Instant createdAt,
        Instant monitorFrom,
        Instant monitorUntil,
        LastCheck lastCheck,
        long version,
        java.util.List<HistoryEvent> history) {

    public JourneyRecord {
        Objects.requireNonNull(id, "id");
        country = country == null ? Country.FI : country;
        travellerType = travellerType == null ? TravellerType.LIGHT : travellerType;
        Objects.requireNonNull(journey, "journey");
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(tracker, "tracker");
        Objects.requireNonNull(monitorFrom, "monitorFrom");
        Objects.requireNonNull(monitorUntil, "monitorUntil");
        history = history == null ? java.util.List.of() : java.util.List.copyOf(history);
    }

    /** A record without history (a new journey, or one saved before the feed existed). */
    public JourneyRecord(String id, Country country, Journey journey, TripPlan plan, TravellerType travellerType,
                         JourneyStatus status, TrackerState tracker, Instant createdAt, Instant monitorFrom,
                         Instant monitorUntil, LastCheck lastCheck, long version) {
        this(id, country, journey, plan, travellerType, status, tracker, createdAt, monitorFrom, monitorUntil,
                lastCheck, version, java.util.List.of());
    }

    public JourneyRecord withStatus(JourneyStatus s) {
        return new JourneyRecord(id, country, journey, plan, travellerType, s, tracker,
                createdAt, monitorFrom, monitorUntil, lastCheck, version, history);
    }


    public JourneyRecord withCheck(TrackerState t, LastCheck check) {
        return new JourneyRecord(id, country, journey, plan, travellerType, status, t,
                createdAt, monitorFrom, monitorUntil, check, version, history);
    }

    /** With this check recorded in the history, if it changed something worth a line. */
    public JourneyRecord withHistoryFrom(LastCheck check) {
        if (check == null || check.leg1Eta() == null) {
            return this;
        }
        HistoryEvent e = new HistoryEvent(check.checkedAt(), check.state(), check.chancePercent(),
                check.minutesToChange(), check.leg1Eta());
        return new JourneyRecord(id, country, journey, plan, travellerType, status, tracker,
                createdAt, monitorFrom, monitorUntil, lastCheck, version, HistoryEvent.append(history, e));
    }

    public JourneyRecord withVersion(long v) {
        return new JourneyRecord(id, country, journey, plan, travellerType, status, tracker,
                createdAt, monitorFrom, monitorUntil, lastCheck, v, history);
    }
}
