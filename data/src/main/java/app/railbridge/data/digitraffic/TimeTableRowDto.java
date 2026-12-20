package app.railbridge.data.digitraffic;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;

/** One row of a Digitraffic timetable. Times arrive as UTC ISO-8601 strings. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TimeTableRowDto(
        String stationShortCode,
        String type,               // "ARRIVAL" or "DEPARTURE"
        boolean trainStopping,
        Boolean commercialStop,    // absent on pass-through rows
        String commercialTrack,    // may be absent or blank
        boolean cancelled,
        Instant scheduledTime,
        Instant liveEstimateTime,  // may be absent
        Instant actualTime) {      // absent until it happens
}
