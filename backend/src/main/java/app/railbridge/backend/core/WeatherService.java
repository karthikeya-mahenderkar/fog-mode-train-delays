package app.railbridge.backend.core;

import app.railbridge.engine.model.WeatherCaution;

/** The weather at a station, for the change-time caution and the page. */
public interface WeatherService {

    /** Never throws: unknown weather is {@link WeatherCaution#NONE}. */
    WeatherCaution at(Country country, Station station);

    WeatherService NONE = (country, station) -> WeatherCaution.NONE;
}
