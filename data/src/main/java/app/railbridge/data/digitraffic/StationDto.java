package app.railbridge.data.digitraffic;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** One row of {@code GET metadata/stations}. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record StationDto(
        String stationShortCode,
        String stationName,
        boolean passengerTraffic,
        String countryCode,
        String type,
        Double latitude,
        Double longitude) {
}
