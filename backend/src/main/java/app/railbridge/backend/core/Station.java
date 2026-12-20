package app.railbridge.backend.core;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A passenger station: code ("PSL", "SC") and name ("Pasila", "Secunderabad Jn"). Coordinates
 * when the source has them (Digitraffic does; RailRadar's station list doesn't).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Station(String code, String name, Double latitude, Double longitude) {

    public Station(String code, String name) {
        this(code, name, null, null);
    }
}
