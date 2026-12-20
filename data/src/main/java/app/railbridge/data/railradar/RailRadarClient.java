package app.railbridge.data.railradar;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import app.railbridge.data.Json;
import app.railbridge.engine.TrainDataSource;
import app.railbridge.engine.model.TrainStatus;

import java.io.IOException;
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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Live Indian Railways data from RailRadar (https://railradar.in/docs). Needs an API key.
 *
 * <p>Endpoints used:
 * <ul>
 *   <li>{@code GET /v1/trains/{number}/live?date=}: one run (date = the day it started), with a
 *       forecast for every stop ahead</li>
 *   <li>{@code GET /v1/trains/between/{from}/{to}?date=&live=true}: trains between two stations,
 *       for the date the train is at {@code from}</li>
 *   <li>{@code GET /v1/lookup/stations/compressed}: every station code and name</li>
 * </ul>
 *
 * <p><b>The free plan allows 500 calls a month.</b> Every response says how many are left
 * ({@code X-RateLimit-Remaining-Month}); once that drops to {@code reserve} we stop calling and
 * report "paused", so a demo still has calls left. Live positions are crowdsourced GPS from
 * RailRadar users on board, so treat them as approximate.
 */
public final class RailRadarClient implements TrainDataSource {

    public static final URI DEFAULT_BASE = URI.create("https://api.railradar.in/");
    /** Stop calling when this many monthly calls are left. */
    public static final int DEFAULT_RESERVE = 30;
    /**
     * Some networks stall now and then while connecting to RailRadar (we measured about 1 in 5
     * attempts hanging for 10 s while the rest connect in 0.14 s). So: give up on a connection
     * quickly and try again, rather than wait. A failed connection never reaches RailRadar, so it
     * doesn't count against the monthly quota.
     */
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    static final int ATTEMPTS = 3;
    static final String NOT_RESPONDING =
            "India's live train data (RailRadar) isn't responding right now. Please try again in a minute.";

    private final HttpClient http;
    private final URI base;
    private final String apiKey;
    private final Clock clock;
    private final int reserve;
    private final ObjectMapper mapper = Json.mapper();
    /** Calls left this month, from the latest response; -1 until we know. */
    private final AtomicInteger remaining = new AtomicInteger(-1);

    public RailRadarClient(String apiKey, Clock clock) {
        this(HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build(), DEFAULT_BASE, apiKey, clock, DEFAULT_RESERVE);
    }

    public RailRadarClient(HttpClient http, URI base, String apiKey, Clock clock, int reserve) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("a RailRadar API key is needed");
        }
        this.http = http;
        this.base = base;
        this.apiKey = apiKey.strip();
        this.clock = clock;
        this.reserve = reserve;
    }

    @Override
    public Optional<TrainStatus> train(int number, LocalDate startDate) {
        Instant fetchedAt = clock.instant();
        return get("v1/trains/" + number + "/live?date=" + startDate)
                .map(data -> RailRadarMapper.live(data, number, startDate, fetchedAt));
    }

    /**
     * Trains leaving {@code from} at or after {@code after}. Asks for that day (in India), and the
     * next day too only when the first gives fewer than {@code limit}, to save calls.
     */
    @Override
    public List<TrainStatus> trainsBetween(String from, String to, Instant after, int limit) {
        LocalDate day = after.atZone(RailRadarMapper.IST).toLocalDate();
        List<TrainStatus> found = new ArrayList<>(between(from, to, day, after));
        if (found.size() < limit) {
            found.addAll(between(from, to, day.plusDays(1), after));
        }
        return found.stream()
                .sorted(Comparator.comparing(t -> t.stops().getFirst().scheduled()))
                .limit(limit)
                .toList();
    }

    private List<TrainStatus> between(String from, String to, LocalDate day, Instant after) {
        Instant fetchedAt = clock.instant();
        return get("v1/trains/between/" + segment(from) + "/" + segment(to) + "?date=" + day + "&live=true")
                .map(data -> {
                    List<TrainStatus> list = new ArrayList<>();
                    for (JsonNode row : data.path("trains")) {
                        RailRadarMapper.between(row, day, fetchedAt)
                                .filter(t -> !t.stops().getFirst().best().isBefore(after))
                                .ifPresent(list::add);
                    }
                    return list;
                })
                .orElse(List.of());
    }

    /** Station code → name, e.g. "SC" → "Secunderabad Jn". One call; cache it. */
    public List<String[]> stations() {
        String text = get("v1/lookup/stations/compressed").map(JsonNode::asText).orElse("");
        List<String[]> out = new ArrayList<>();
        for (String line : text.split("\n")) {
            int bar = line.indexOf('|');
            if (bar > 0 && bar < line.length() - 1) {
                out.add(new String[]{line.substring(0, bar).strip(), line.substring(bar + 1).strip()});
            }
        }
        return out;
    }

    /** Calls left this month as last reported, or -1 before the first call. */
    public int remainingThisMonth() {
        return remaining.get();
    }

    /** The {@code data} of a successful response; empty for "no such train" or "not running that day". */
    private Optional<JsonNode> get(String pathAndQuery) {
        int left = remaining.get();
        if (left >= 0 && left <= reserve) {
            throw new RailRadarException("Live India data is paused: only " + left
                    + " RailRadar calls are left this month (kept in reserve).");
        }
        URI uri = base.resolve(pathAndQuery);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + apiKey)
                .header("Accept", "application/json")
                .GET()
                .build();
        HttpResponse<String> response = send(request);
        response.headers().firstValue("X-RateLimit-Remaining-Month").ifPresent(v -> {
            try {
                remaining.set(Integer.parseInt(v.strip()));
            } catch (NumberFormatException ignored) {
                // keep the previous value
            }
        });
        int status = response.statusCode();
        if (status == 404 || status == 422) {
            return Optional.empty(); // TRAIN_NOT_FOUND / STATION_NOT_FOUND / TRAIN_NOT_RUNNING
        }
        if (status == 429) {
            throw new RailRadarException("RailRadar's rate limit was reached; trying again later.");
        }
        if (status == 401 || status == 403) {
            throw new RailRadarException("RailRadar refused the API key (HTTP " + status + ").");
        }
        if (status != 200) {
            throw new RailRadarException("RailRadar answered HTTP " + status + ".");
        }
        try {
            JsonNode body = mapper.readTree(response.body());
            if (!body.path("success").asBoolean(false)) {
                throw new RailRadarException("RailRadar error: " + body.path("error").path("message").asText("unknown"));
            }
            return Optional.of(body.path("data"));
        } catch (IOException e) {
            throw new RailRadarException("RailRadar sent something we could not read.");
        }
    }

    /** Sends, retrying when the connection stalls or drops (up to {@link #ATTEMPTS} times). */
    private HttpResponse<String> send(HttpRequest request) {
        for (int attempt = 1; ; attempt++) {
            try {
                return http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            } catch (IOException e) {
                if (attempt >= ATTEMPTS) {
                    throw new RailRadarException(NOT_RESPONDING);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RailRadarException(NOT_RESPONDING);
            }
            try {
                Thread.sleep(200L * attempt); // a short pause, then a fresh connection
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RailRadarException(NOT_RESPONDING);
            }
        }
    }

    private static String segment(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
