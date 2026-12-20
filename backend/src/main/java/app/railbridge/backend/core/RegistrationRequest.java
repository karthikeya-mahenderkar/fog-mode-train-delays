package app.railbridge.backend.core;

import java.time.LocalDate;

/**
 * What the passenger fills in. Station codes are Digitraffic short codes ("PSL"); train numbers
 * are the numbers shown on the timetable (8573 for "U 8573").
 *
 * @param date               the day of the trip (Finnish date of leg 1's departure)
 * @param leg2Date           optional: only needed if leg 2 is filed under another day; by default
 *                           we try {@code date}, then the next day (a trip across midnight)
 * @param extraChangeMinutes optional, older form: extra minutes on top of the station's minimum, 0–30
 * @param country            optional: FI (default) or IN
 * @param changeMinutes      optional: the passenger's own change time, 3–15 min (replaces the station's minimum)
 * @param travellerType      optional: LIGHT, LUGGAGE, SENIOR_OR_CHILD or WHEELCHAIR (suggests a change time)
 */
public record RegistrationRequest(
        String origin,
        Integer leg1Train,
        String transfer,
        Integer leg2Train,
        String destination,
        LocalDate date,
        LocalDate leg2Date,
        Integer extraChangeMinutes,
        String country,
        Integer changeMinutes,
        String travellerType) {

    /** The older form, without country or chosen change time (Finland). */
    public RegistrationRequest(String origin, Integer leg1Train, String transfer, Integer leg2Train,
                               String destination, java.time.LocalDate date, java.time.LocalDate leg2Date,
                               Integer extraChangeMinutes) {
        this(origin, leg1Train, transfer, leg2Train, destination, date, leg2Date, extraChangeMinutes, null, null, null);
    }
}
