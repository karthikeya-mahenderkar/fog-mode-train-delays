package app.railbridge.data.weather;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import app.railbridge.data.Json;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;

/**
 * Open-Meteo (https://open-meteo.com): current weather and place-name lookup. Free, no API key
 * (data under CC BY 4.0). Any failure returns empty: weather is a nice-to-have, never a reason
 * for a check to fail.
 */
public final class OpenMeteoClient {

    /** Current conditions at a point. */
    public record Reading(double temperatureC, int weatherCode, Double visibilityM) {
    }

    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private final HttpClient http;
    private final ObjectMapper mapper = Json.mapper();

    public OpenMeteoClient() {
        this(HttpClient.newBuilder().connectTimeout(TIMEOUT).build());
    }

    public OpenMeteoClient(HttpClient http) {
        this.http = http;
    }

    public Optional<Reading> current(double latitude, double longitude) {
        return get(String.format(Locale.ROOT,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                        + "&current=temperature_2m,weather_code,visibility&timezone=UTC", latitude, longitude))
                .map(body -> body.path("current"))
                .filter(c -> c.has("temperature_2m") && c.has("weather_code"))
                .map(c -> new Reading(c.path("temperature_2m").asDouble(), c.path("weather_code").asInt(),
                        c.hasNonNull("visibility") ? c.path("visibility").asDouble() : null));
    }

    /** Coordinates of a place, e.g. ("Vijayawada", "IN"). */
    public Optional<double[]> locate(String placeName, String countryCode) {
        return get("https://geocoding-api.open-meteo.com/v1/search?count=1&name="
                + URLEncoder.encode(placeName, StandardCharsets.UTF_8) + "&countryCode=" + countryCode)
                .map(body -> body.path("results").path(0))
                .filter(r -> r.has("latitude") && r.has("longitude"))
                .map(r -> new double[]{r.path("latitude").asDouble(), r.path("longitude").asDouble()});
    }

    private Optional<JsonNode> get(String url) {
        try {
            HttpResponse<String> r = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).GET().build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return r.statusCode() == 200 ? Optional.of(mapper.readTree(r.body())) : Optional.empty();
        } catch (IOException e) {
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }
}
