package app.railbridge.backend.core;

import java.util.Optional;

/** Where journeys live (DynamoDB in AWS, a map in tests). */
public interface JourneyStore {

    Optional<JourneyRecord> find(String id);

    /**
     * Saves {@code record} if the stored copy still has {@code record.version()} (or none exists
     * and the version is 0). Returns the record as saved, with the version increased by one.
     *
     * @throws ConcurrentUpdateException if someone else saved it in between
     */
    JourneyRecord save(JourneyRecord record);
}
