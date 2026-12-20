package app.railbridge.backend.lambda;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestStreamHandler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import app.railbridge.data.Json;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/**
 * Lambda entry point behind the Function URL. It unpacks the HTTP event (payload format 2.0),
 * hands it to {@link ApiRouter} and packs the answer. CORS is configured on the Function URL.
 */
public final class ApiHandler implements RequestStreamHandler {

    private final ObjectMapper json = Json.mapper();
    private final ApiRouter router;

    public ApiHandler() {
        this(Wiring.get().apiRouter());
    }

    ApiHandler(ApiRouter router) {
        this.router = router;
    }

    @Override
    public void handleRequest(InputStream in, OutputStream out, Context context) throws IOException {
        JsonNode event = json.readTree(in);
        String method = event.path("requestContext").path("http").path("method").asText("GET");
        String path = event.path("rawPath").asText("/");
        Map<String, String> query = new HashMap<>();
        event.path("queryStringParameters").fields().forEachRemaining(e -> query.put(e.getKey(), e.getValue().asText()));
        String body = event.hasNonNull("body") ? event.get("body").asText() : null;
        if (body != null && event.path("isBase64Encoded").asBoolean(false)) {
            body = new String(Base64.getDecoder().decode(body), StandardCharsets.UTF_8);
        }

        ApiRouter.Response response;
        try {
            response = router.handle(method, path, query, body);
        } catch (RuntimeException e) {
            // Log the cause for us; tell the caller nothing internal.
            System.out.println("ERROR " + method + " " + path + ": " + e);
            response = new ApiRouter.Response(500, Map.of("error", "Something went wrong on our side."));
        }
        System.out.println(method + " " + path + " -> " + response.status());

        json.writeValue(out, Map.of(
                "statusCode", response.status(),
                "headers", Map.of("Content-Type", "application/json"),
                "body", json.writeValueAsString(response.body())));
    }
}
