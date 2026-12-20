package app.railbridge.backend.core;

import java.time.Instant;

/**
 * One train the passenger could pick for a leg.
 *
 * @param date           Digitraffic departure date (what registration needs, with the number)
 * @param departure      best known departure from {@code from} (actual, estimate or timetable)
 * @param delayMinutes   departure minus timetable, in whole minutes (0 if on time or unknown)
 */
public record TrainOption(
        int number,
        String label,
        String date,
        Instant scheduledDeparture,
        Instant departure,
        Instant arrival,
        String departureTrack,
        String arrivalTrack,
        long delayMinutes,
        boolean cancelled) {
}
