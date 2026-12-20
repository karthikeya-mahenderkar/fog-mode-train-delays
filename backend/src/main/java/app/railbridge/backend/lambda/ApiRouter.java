package app.railbridge.backend.lambda;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import app.railbridge.backend.core.InvalidRequestException;
import app.railbridge.backend.core.JourneyRecord;
import app.railbridge.backend.core.JourneyService;
import app.railbridge.backend.core.RegistrationRequest;
import app.railbridge.backend.core.CheckService;
import app.railbridge.backend.core.Country;
import app.railbridge.backend.core.Railway;
import app.railbridge.backend.core.Railways;
import app.railbridge.backend.core.TravellerType;
import app.railbridge.data.Json;
import app.railbridge.data.digitraffic.DigitrafficException;
import app.railbridge.engine.DataUnavailableException;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The HTTP API, independent of Lambda: the Lambda handler and the local dev server both use it.
 *
 * <pre>
 * GET    /countries                     which railways this server can watch, with their settings
 * GET    /stations[?country=IN]         passenger stations (code + name); Finland by default
 * GET    /trains?from=KE&amp;to=PSL[&amp;after=ISO][&amp;country=IN]  the next trains between two stations
 * POST   /journeys                      register a trip (JSON body: {@link RegistrationRequest}) → 201,
 *                                       with a first estimate already in lastCheck
 * POST   /estimate                      the same body as POST /journeys: how the connection looks now,
 *                                       without saving anything (shown before "Start watching")
 * GET    /journeys/{id}                 status and the latest check
 * DELETE /journeys/{id}                 stop watching
 * </pre>
 */
public final class ApiRouter {

    public record Response(int status, Object body) {
    }

    private static final Pattern JOURNEY = Pattern.compile("^/journeys/([0-9a-fA-F-]{36})/?$");


    private final JourneyService journeys;
    private final CheckService checks;
    private final Railways railways;
    private final Clock clock;
    private final double clockRate;
    private final ObjectMapper json = Json.mapper();

    public ApiRouter(JourneyService journeys, CheckService checks, Railways railways, Clock clock, double clockRate) {
        this.journeys = journeys;
        this.checks = checks;
        this.railways = railways;
        this.clock = clock;
        this.clockRate = clockRate;
    }

    public Response handle(String method, String path, Map<String, String> query, String body) {
        try {
            String p = path.length() > 1 && path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
            switch (p) {
                case "/countries":
                    return "GET".equals(method) ? ok(countries()) : methodNotAllowed();
                case "/stations":
                    return "GET".equals(method) ? ok(railway(query).stations().stations()) : methodNotAllowed();
                case "/trains":
                    return "GET".equals(method)
                            ? ok(railway(query).search().between(query.get("from"), query.get("to"),
                                    instant(query.get("after"))))
                            : methodNotAllowed();
                case "/journeys":
                    return "POST".equals(method) ? register(body) : methodNotAllowed();
                case "/estimate":
                    return "POST".equals(method) ? estimate(body) : methodNotAllowed();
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
        } catch (DataUnavailableException e) {
            return error(503, e.getMessage());
        }
    }

    private RegistrationRequest request(String body) {
        try {
            return json.readValue(body == null ? "" : body, RegistrationRequest.class);
        } catch (JsonProcessingException e) {
            throw new InvalidRequestException("The request body must be JSON with origin, leg1Train, "
                    + "transfer, leg2Train, destination and (optionally) date, country, changeMinutes.");
        }
    }

    private Response estimate(String body) {
        JourneyService.Prepared p = journeys.prepare(request(body), "estimate");
        return ok(JourneyView.check(checks.preview(p.country(), p.journey())));
    }

    private Response register(String body) {
        RegistrationRequest req = request(body);
        JourneyRecord saved = journeys.register(req);
        // A first estimate right away, so the passenger sees where they stand when they click
        // "Start watching", not only when the scheduled checks begin (for India, up to hours later).
        // Both trains were just fetched to validate the trip, so for India the cache answers this:
        // no extra RailRadar calls. If it fails, the journey is still registered.
        try {
            checks.run(saved.id());
        } catch (RuntimeException e) {
            // the next scheduled check will try again
        }
        return new Response(201, view(journeys.find(saved.id()).orElse(saved)));
    }


    /** What the page needs to offer each country. */
    public record CountryInfo(String code, String name, String timeZone, String dataSource,
                              Integer defaultChangeMinutes, int minChangeMinutes, int maxChangeMinutes,
                              List<Map<String, Object>> travellerTypes) {
    }

    private List<CountryInfo> countries() {
        List<Map<String, Object>> types = java.util.Arrays.stream(TravellerType.values())
                .map(t -> Map.<String, Object>of("code", t.name(), "label", t.label(), "extraMinutes", t.extraMinutes()))
                .toList();
        return railways.countries().stream().map(c -> new CountryInfo(c.name(), c.displayName(), c.zone().getId(),
                c.source(), c.defaultChangeMinutes(), Country.MIN_CHANGE_MINUTES, Country.MAX_CHANGE_MINUTES, types))
                .toList();
    }

    private Railway railway(Map<String, String> query) {
        return railways.get(Country.of(query.get("country")));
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
