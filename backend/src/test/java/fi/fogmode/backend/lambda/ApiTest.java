package fi.fogmode.backend.lambda;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import fi.fogmode.backend.core.Harness;
import fi.fogmode.backend.core.JourneyStatus;
import fi.fogmode.data.Json;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import fi.fogmode.backend.core.Station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The HTTP API end to end: Function URL event in, HTTP response out, fakes behind it. */
class ApiTest {

    private final ObjectMapper json = Json.mapper();
    private final Harness h = new Harness();
    private final ApiHandler handler = new ApiHandler(new ApiRouter(h.journeys, h.trainSearch,
            () -> List.of(new Station("PSL", "Pasila")), h.clock, 1.0));

    static final String BODY = """
            {"email":"Passenger@example.com","origin":"KE","leg1Train":9671,"transfer":"PSL",
             "leg2Train":8573,"destination":"LPV","date":"2026-12-17","extraChangeMinutes":1}""";

    /** Sends a Lambda Function URL event (payload format 2.0) and returns {status, body}. */
    private JsonNode call(String method, String path, String body, boolean base64) throws Exception {
        return call(method, path, Map.of(), body, base64);
    }

    private JsonNode call(String method, String path, Map<String, String> query, String body, boolean base64)
            throws Exception {
        String encoded = body == null ? null : base64
                ? Base64.getEncoder().encodeToString(body.getBytes(StandardCharsets.UTF_8)) : body;
        var event = json.createObjectNode();
        event.put("rawPath", path);
        event.putObject("requestContext").putObject("http").put("method", method);
        event.put("isBase64Encoded", base64);
        if (!query.isEmpty()) query.forEach(event.putObject("queryStringParameters")::put);
        if (encoded != null) event.put("body", encoded);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        handler.handleRequest(new ByteArrayInputStream(json.writeValueAsBytes(event)), out, null);
        JsonNode response = json.readTree(out.toByteArray());
        assertEquals("application/json", response.path("headers").path("Content-Type").asText());
        var result = json.createObjectNode();
        result.put("status", response.path("statusCode").asInt());
        result.set("body", json.readTree(response.path("body").asText()));
        return result;
    }

    @Test
    @DisplayName("POST /journeys registers and says 'check your inbox'; the email is masked")
    void register() throws Exception {
        JsonNode r = call("POST", "/journeys", BODY, true);
        assertEquals(201, r.get("status").asInt());
        JsonNode body = r.get("body");
        assertEquals("ACTIVE", body.get("status").asText());
        assertEquals("pa***@example.com", body.get("email").asText());
        assertFalse(body.get("emailConfirmed").asBoolean());
        assertTrue(body.get("message").asText().contains("Check your inbox"));
        assertEquals(1, body.get("trip").get("extraChangeMinutes").asInt());
        assertTrue(body.get("lastCheck").isNull());
        assertEquals("R 9671", body.get("trip").get("leg1").get("train").asText());
        assertEquals("2026-12-17T16:38:00Z", body.get("trip").get("leg2").get("departure").asText());
        assertEquals("2026-12-17T16:05:00Z", body.get("now").asText());
        assertFalse(r.toString().contains("passenger@example.com"), "full address never returned");
    }

    @Test
    @DisplayName("GET shows the last check; DELETE stops; unknown ids are 404")
    void statusAndStop() throws Exception {
        String id = call("POST", "/journeys", BODY, false).get("body").get("id").asText();
        h.notifier.confirmedEmails.add(Harness.EMAIL);
        h.clock.set(Harness.at("16:15"));
        h.checks.run(id);

        JsonNode got = call("GET", "/journeys/" + id, null, false).get("body");
        assertTrue(got.get("emailConfirmed").asBoolean());
        assertEquals("AT_RISK", got.get("lastCheck").get("state").asText());
        JsonNode check = got.get("lastCheck");
        assertEquals("2026-12-17T16:38:00Z", check.get("leg2Departure").asText());
        assertEquals("3", check.get("leg2Track").asText());
        assertEquals(4, check.get("minimumChangeMinutes").asInt(), "~3 min + 1 min personal extra");
        assertEquals(6, check.get("plannedChangeMinutes").asInt(), "4 + 2 for the platform change");
        assertFalse(check.get("leg2Departed").asBoolean());
        assertEquals("E 8577", check.get("alternative").asText());
        assertEquals("2026-12-17T16:48:00Z", check.get("alternativeDeparture").asText());

        JsonNode stopped = call("DELETE", "/journeys/" + id, null, false);
        assertEquals(200, stopped.get("status").asInt());
        assertEquals("STOPPED", stopped.get("body").get("status").asText());
        assertEquals(JourneyStatus.STOPPED, h.store.items.get(id).status());

        assertEquals(404, call("GET", "/journeys/00000000-0000-0000-0000-000000000999", null, false).get("status").asInt());
        assertEquals(404, call("GET", "/nothing", null, false).get("status").asInt());
    }

    @Test
    @DisplayName("Bad input is a 400 with a readable message; wrong method is 405")
    void errors() throws Exception {
        JsonNode bad = call("POST", "/journeys", "{not json", false);
        assertEquals(400, bad.get("status").asInt());
        assertTrue(bad.get("body").get("error").asText().contains("must be JSON"));

        JsonNode wrongTrain = call("POST", "/journeys", BODY.replace("9671", "1234"), false);
        assertEquals(400, wrongTrain.get("status").asInt());
        assertTrue(wrongTrain.get("body").get("error").asText().contains("can't find train 1234"));

        assertEquals(405, call("PUT", "/journeys", BODY, false).get("status").asInt());
    }

    @Test
    @DisplayName("GET /stations and GET /trains help the passenger pick trains instead of typing numbers")
    void lookups() throws Exception {
        assertEquals("Pasila", call("GET", "/stations", null, false).get("body").get(0).get("name").asText());

        JsonNode leg1 = call("GET", "/trains", Map.of("from", "KE", "to", "PSL"), null, false).get("body");
        assertEquals(1, leg1.size());
        assertEquals(9671, leg1.get(0).get("number").asInt());
        assertEquals("2026-12-17T16:27:00Z", leg1.get(0).get("arrival").asText());

        JsonNode leg2 = call("GET", "/trains", Map.of("from", "psl", "to", "LPV", "after", "2026-12-17T16:27:00Z"),
                null, false).get("body");
        assertEquals("U 8573,E 8577,U 8581", String.join(",",
                leg2.findValuesAsText("label")));
        assertEquals("3", leg2.get(0).get("departureTrack").asText());

        assertEquals(400, call("GET", "/trains", Map.of("from", "KE"), null, false).get("status").asInt());
        assertEquals(400, call("GET", "/trains", Map.of("from", "KE", "to", "PSL", "after", "soon"), null, false)
                .get("status").asInt());
    }

    @Test
    @DisplayName("Email masking keeps just enough to recognise your own address")
    void mask() {
        assertEquals("ab***@x.fi", JourneyView.mask("abcdef@x.fi"));
        assertEquals("a***@x.fi", JourneyView.mask("ab@x.fi"));
    }
}
