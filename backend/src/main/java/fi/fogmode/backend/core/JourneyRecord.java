package fi.fogmode.backend.core;

import fi.fogmode.engine.TrackerState;
import fi.fogmode.engine.model.Journey;

import java.time.Instant;
import java.util.Objects;

/**
 * Everything stored about one registered journey (one DynamoDB item).
 *
 * @param email           lower-cased; used only to address alerts, never logged
 * @param plan            train names and timetabled times, as at registration
 * @param subscriptionArn the SNS email subscription for this address
 * @param emailConfirmed  cached "yes" once the passenger clicked the confirmation link
 * @param monitorFrom     first scheduled check
 * @param monitorUntil    last scheduled check; a safety stop if leg 2 never reports leaving
 * @param lastCheck       null until the first check has run
 * @param version         optimistic lock: a save only succeeds if nobody saved in between
 */
public record JourneyRecord(
        String id,
        String email,
        Journey journey,
        TripPlan plan,
        JourneyStatus status,
        TrackerState tracker,
        String subscriptionArn,
        boolean emailConfirmed,
        Instant createdAt,
        Instant monitorFrom,
        Instant monitorUntil,
        LastCheck lastCheck,
        long version) {

    public JourneyRecord {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(email, "email");
        Objects.requireNonNull(journey, "journey");
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(tracker, "tracker");
        Objects.requireNonNull(monitorFrom, "monitorFrom");
        Objects.requireNonNull(monitorUntil, "monitorUntil");
    }

    public JourneyRecord withStatus(JourneyStatus s) {
        return new JourneyRecord(id, email, journey, plan, s, tracker, subscriptionArn, emailConfirmed,
                createdAt, monitorFrom, monitorUntil, lastCheck, version);
    }

    public JourneyRecord withEmailConfirmed(boolean confirmed) {
        return new JourneyRecord(id, email, journey, plan, status, tracker, subscriptionArn, confirmed,
                createdAt, monitorFrom, monitorUntil, lastCheck, version);
    }

    public JourneyRecord withCheck(TrackerState t, LastCheck check) {
        return new JourneyRecord(id, email, journey, plan, status, t, subscriptionArn, emailConfirmed,
                createdAt, monitorFrom, monitorUntil, check, version);
    }

    public JourneyRecord withVersion(long v) {
        return new JourneyRecord(id, email, journey, plan, status, tracker, subscriptionArn, emailConfirmed,
                createdAt, monitorFrom, monitorUntil, lastCheck, v);
    }
}
