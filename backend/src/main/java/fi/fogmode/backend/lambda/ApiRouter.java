package fi.fogmode.backend.lambda;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import fi.fogmode.backend.core.InvalidRequestException;
import fi.fogmode.backend.core.JourneyRecord;
import fi.fogmode.backend.core.JourneyService;
import fi.fogmode.backend.core.RegistrationRequest;
import fi.fogmode.backend.core.StationCatalog;
import fi.fogmode.backend.core.TrainSearch;
import fi.fogmode.data.Json;
import fi.fogmode.data.digitraffic.DigitrafficException;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The HTTP API, independent of Lambda: the Lambda handler and the local dev server both use it.
 *
 * <pre>
 * GET    /stations                      Finnish passenger stations (code + name)
 * GET    /trains?from=KE&amp;to=PSL[&amp;after=ISO]  the next trains between two stations
 * POST   /journeys                      register a trip (JSON body: {@link RegistrationRequest}) → 201
 * GET    /journeys/{id}                 status, last check, "check your inbox" until confirmed
 * DELETE /journeys/{id}                 stop watching
 * </pre>
 */
public final class ApiRouter {

    public record Response(int status, Object body) {
    }

    private static final Pattern JOURNEY = Pattern.compile("^/journeys/([0-9a-fA-F-]{36})/?$");

    private final JourneyService journeys;
    private final TrainSearch trains;
    private final StationCatalog stations;
    private final Clock clock;
    private final double clockRate;
    private final ObjectMapper json = Json.mapper();

    public ApiRouter(JourneyService journeys, TrainSearch trains, StationCatalog stations, Clock clock,
                     double clockRate) {
        this.journeys = journeys;
        this.trains = trains;
        this.stations = stations;
        this.clock = clock;
        this.clockRate = clockRate;
    }

    public Response handle(String method, String path, Map<String, String> query, String body) {
        try {
            String p = path.length() > 1 && path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
            switch (p) {
                case "/stations":
                    return "GET".equals(method) ? ok(stations.stations()) : methodNotAllowed();
                case "/trains":
                    return "GET".equals(method)
                            ? ok(trains.between(query.get("from"), query.get("to"), instant(query.get("after"))))
                            : methodNotAllowed();
                case "/journeys":
                    return "POST".equals(method) ? register(body) : methodNotAllowed();
                default:
                    break;
            }
            Matcher m = JOURNEY.matcher(path);
            if (m.matches()) {
                String id = m.group(1).toLowerCase();
                return switch (method) {
                    case "GET" -> journeys.find(id).map(r -> ok(view(r))).orElseGet(ApiRouter::notFound);
                    case "DELETE" -> journeys.stop(id).map(r -> ok(view(r))).orElseGet(ApiRouter::notFound);
                    default -> methodNotAllowed();
                };
            }
            return notFound();
        } catch (InvalidRequestException e) {
            return error(400, e.getMessage());
        } catch (DigitrafficException e) {
            return error(503, "Train data is not available right now. Please try again in a minute.");
        }
    }

    private Response register(String body) {
        RegistrationRequest req;
        try {
            req = json.readValue(body == null ? "" : body, RegistrationRequest.class);
        } catch (JsonProcessingException e) {
            throw new InvalidRequestException("The request body must be JSON with email, origin, leg1Train, "
                    + "transfer, leg2Train, destination and (optionally) date, extraChangeMinutes.");
        }
        return new Response(201, view(journeys.register(req)));
    }

    private JourneyView view(JourneyRecord r) {
        return JourneyView.of(r, clock.instant(), clockRate);
    }

    private static Instant instant(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(s);
        } catch (DateTimeParseException e) {
            throw new InvalidRequestException("after must be an ISO time such as 2026-12-17T16:00:00Z.");
        }
    }

    private static Response ok(Object body) {
        return new Response(200, body);
    }

    private static Response notFound() {
        return error(404, "Not found.");
    }

    private static Response methodNotAllowed() {
        return error(405, "Method not allowed.");
    }

    private static Response error(int status, String message) {
        return new Response(status, Map.of("error", message));
    }
}
