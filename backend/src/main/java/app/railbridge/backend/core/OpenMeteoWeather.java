package app.railbridge.backend.core;

import app.railbridge.data.weather.OpenMeteoClient;
import app.railbridge.engine.model.WeatherCaution;
import app.railbridge.engine.policy.WeatherPolicy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Weather from Open-Meteo, cached for 15 minutes per station (weather changes slowly, and the
 * check runs every minute in Finland). Stations without coordinates (RailRadar's list) are
 * located once by name, e.g. "Vijayawada Jn" → "Vijayawada".
 */
public final class OpenMeteoWeather implements WeatherService {

    static final Duration TTL = Duration.ofMinutes(15);

    private record Cached(WeatherCaution value, Instant at) {
    }

    private final OpenMeteoClient client;
    private final Clock clock;
    private final Map<String, Cached> weather = new ConcurrentHashMap<>();
    private final Map<String, Optional<double[]>> places = new ConcurrentHashMap<>();

    public OpenMeteoWeather(OpenMeteoClient client, Clock clock) {
        this.client = client;
        this.clock = clock;
    }

    @Override
    public WeatherCaution at(Country country, Station station) {
        if (station == null) {
            return WeatherCaution.NONE;
        }
        String key = country + ":" + station.code();
        Instant now = clock.instant();
        Cached c = weather.get(key);
        if (c != null && Duration.between(c.at(), now).compareTo(TTL) < 0) {
            return c.value();
        }
        WeatherCaution value = coordinates(country, station)
                .flatMap(p -> client.current(p[0], p[1]))
                .map(r -> WeatherPolicy.caution(r.temperatureC(), r.weatherCode(), r.visibilityM()))
                .orElse(WeatherCaution.NONE);
        weather.put(key, new Cached(value, now));
        return value;
    }

    private Optional<double[]> coordinates(Country country, Station s) {
        if (s.latitude() != null && s.longitude() != null) {
            return Optional.of(new double[]{s.latitude(), s.longitude()});
        }
        return places.computeIfAbsent(country + ":" + s.code(), k -> {
            Optional<double[]> found = client.locate(placeName(s.name()), country.name());
            return found.isPresent() ? found : client.locate(s.name().split(" ")[0], country.name());
        });
    }

    /** "Vijayawada Jn" → "Vijayawada", "Agra Cantt" → "Agra": station suffixes aren't place names. */
    static String placeName(String stationName) {
        return stationName.replaceAll("(?i)\\b(jn|junction|cantt|cant|central|terminus|city|road|halt|town)\\.?$", "")
                .strip();
    }
}
