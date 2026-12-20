package app.railbridge.data.digitraffic;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import app.railbridge.data.Json;
import app.railbridge.engine.TrainDataSource;
import app.railbridge.engine.model.TrainStatus;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.zip.GZIPInputStream;

/**
 * Live data from Fintraffic Digitraffic (https://rata.digitraffic.fi/api/v1/). Free, no API key.
 *
 * <p>Endpoints used (checked against the official OpenAPI spec at rata.digitraffic.fi/swagger):
 * <ul>
 *   <li>{@code GET trains/{departure_date}/{train_number}}: one train</li>
 *   <li>{@code GET live-trains/station/{from}/{to}?startDate=&limit=}: trains between two stations,
 *       filtered by departure time from {@code from}</li>
 *   <li>{@code GET live-trains/station/{station}?arriving_trains=N...}: what is arriving at a station</li>
 *   <li>{@code GET metadata/stations}: station codes and names</li>
 * </ul>
 * We send the {@code Digitraffic-User} header and ask for gzip, as the Digitraffic docs request.
 */
public final class DigitrafficClient implements TrainDataSource {

    public static final URI DEFAULT_BASE = URI.create("https://rata.digitraffic.fi/api/v1/");
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final TypeReference<List<TrainDto>> TRAIN_LIST = new TypeReference<>() { };
    private static final TypeReference<List<StationDto>> STATION_LIST = new TypeReference<>() { };

    private final HttpClient http;
    private final URI base;
    private final String userHeader;
    private final Clock clock;
    private final ObjectMapper mapper = Json.mapper();

    /** @param userHeader identifies the app to Digitraffic, e.g. "railbridge/0.1" */
    public DigitrafficClient(String userHeader, Clock clock) {
        this(HttpClient.newBuilder().connectTimeout(TIMEOUT).build(), DEFAULT_BASE, userHeader, clock);
    }

    public DigitrafficClient(HttpClient http, URI base, String userHeader, Clock clock) {
        this.http = http;
        this.base = base;
        this.userHeader = userHeader;
        this.clock = clock;
    }

    // ---- TrainDataSource (engine model) ----

    @Override
    public Optional<TrainStatus> train(int number, LocalDate departureDate) {
        Instant fetchedAt = clock.instant();
        return trainDto(number, departureDate).map(dto -> TrainMapper.toStatus(dto, fetchedAt));
    }

    @Override
    public List<TrainStatus> trainsBetween(String from, String to, Instant after, int limit) {
        Instant fetchedAt = clock.instant();
        return trainsBetweenDtos(from, to, after, limit).stream()
                .map(dto -> TrainMapper.toStatus(dto, fetchedAt))
                .toList();
    }

    // ---- Raw DTO access (used by the demos and the replay recorder) ----

    public Optional<TrainDto> trainDto(int number, LocalDate departureDate) {
        List<TrainDto> result = get("trains/" + departureDate + "/" + number);
        return result.stream().findFirst();
    }

    public List<TrainDto> trainsBetweenDtos(String from, String to, Instant after, int limit) {
        return get("live-trains/station/" + segment(from) + "/" + segment(to)
                + "?startDate=" + after.truncatedTo(ChronoUnit.SECONDS)
                + "&limit=" + limit);
    }

    /** Passenger trains about to arrive at {@code station}; {@code commuterOnly} limits to local trains. */
    public List<TrainDto> arrivingAt(String station, int count, boolean commuterOnly) {
        return get("live-trains/station/" + segment(station)
                + "?arrived_trains=0&arriving_trains=" + count
                + "&departed_trains=0&departing_trains=0&include_nonstopping=false"
                + (commuterOnly ? "&train_categories=Commuter" : ""));
    }

    /** Every station Digitraffic knows (about 560, including freight-only and foreign ones). */
    public List<StationDto> stations() {
        return get("metadata/stations", STATION_LIST);
    }

    private List<TrainDto> get(String pathAndQuery) {
        return get(pathAndQuery, TRAIN_LIST);
    }

    private <T> T get(String pathAndQuery, TypeReference<T> type) {
        URI uri = base.resolve(pathAndQuery);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(TIMEOUT)
                .header("Digitraffic-User", userHeader)
                .header("Accept", "application/json")
                .header("Accept-Encoding", "gzip")
                .GET()
                .build();
        try {
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = decode(response)) {
                if (response.statusCode() != 200) {
                    throw new DigitrafficException("HTTP " + response.statusCode() + " from " + uri);
                }
                return mapper.readValue(body, type);
            }
        } catch (IOException e) {
            throw new DigitrafficException("Request failed: " + uri, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DigitrafficException("Interrupted: " + uri, e);
        }
    }

    /** java.net.http does not decompress for us. */
    private static InputStream decode(HttpResponse<InputStream> response) throws IOException {
        boolean gzip = response.headers().firstValue("Content-Encoding").map("gzip"::equalsIgnoreCase).orElse(false);
        return gzip ? new GZIPInputStream(response.body()) : response.body();
    }

    /** Station codes can contain letters like Ä (e.g. "KÄP"), so encode path segments. */
    private static String segment(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
