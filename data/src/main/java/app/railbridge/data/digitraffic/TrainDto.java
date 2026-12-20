package app.railbridge.data.digitraffic;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.LocalDate;
import java.util.List;

/**
 * A train exactly as Digitraffic returns it (only the fields we use).
 * Kept separate from the engine model so API changes stay in this package.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TrainDto(
        int trainNumber,
        LocalDate departureDate,
        String trainType,
        String commuterLineID,
        boolean cancelled,
        long version,
        List<TimeTableRowDto> timeTableRows) {
}
