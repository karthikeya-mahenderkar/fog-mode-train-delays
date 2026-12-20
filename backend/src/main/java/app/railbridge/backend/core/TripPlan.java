package app.railbridge.backend.core;

import java.time.Instant;

/**
 * The trip as timetabled when it was registered: train names and scheduled times, so the status
 * page can show the plan before the first check has run.
 */
public record TripPlan(
        String leg1Label,
        String leg2Label,
        Instant leg1Departure,
        Instant leg1Arrival,
        Instant leg2Departure,
        Instant leg2Arrival) {
}
