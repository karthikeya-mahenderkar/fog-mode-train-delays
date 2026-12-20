package fi.fogmode.backend.core;

import java.time.LocalDate;

/**
 * What the passenger fills in. Station codes are Digitraffic short codes ("PSL"); train numbers
 * are the numbers shown on the timetable (8573 for "U 8573").
 *
 * @param date               the day of the trip (Finnish date of leg 1's departure)
 * @param leg2Date           optional: only needed if leg 2 is filed under another day; by default
 *                           we try {@code date}, then the next day (a trip across midnight)
 * @param extraChangeMinutes optional: "I walk slowly / have luggage", 0–30
 */
public record RegistrationRequest(
        String email,
        String origin,
        Integer leg1Train,
        String transfer,
        Integer leg2Train,
        String destination,
        LocalDate date,
        LocalDate leg2Date,
        Integer extraChangeMinutes) {
}
