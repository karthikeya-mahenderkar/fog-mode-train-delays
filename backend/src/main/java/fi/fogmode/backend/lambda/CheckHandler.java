package fi.fogmode.backend.lambda;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestStreamHandler;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import fi.fogmode.backend.core.CheckService;
import fi.fogmode.data.Json;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Lambda entry point for EventBridge Scheduler. Input: {@code {"journeyId": "..."}}, once a minute
 * per journey. Logs one line per check (journey id and outcome, never the email address).
 */
public final class CheckHandler implements RequestStreamHandler {

    private final ObjectMapper json = Json.mapper();
    private final CheckService checks;

    public CheckHandler() {
        this(Wiring.get().checkService());
    }

    CheckHandler(CheckService checks) {
        this.checks = checks;
    }

    @Override
    public void handleRequest(InputStream in, OutputStream out, Context context) throws IOException {
        JsonNode event = json.readTree(in);
        String journeyId = event.path("journeyId").asText("");
        if (journeyId.isBlank()) {
            System.out.println("ERROR check event without journeyId");
            return;
        }
        CheckService.Report report = checks.run(journeyId);
        String line = "check " + report.journeyId() + " " + report.outcome() + " state=" + report.state()
                + (report.alertSubject() != null ? " alert=\"" + report.alertSubject() + "\"" : "");
        System.out.println(line);
        out.write(json.writeValueAsString(report).getBytes(StandardCharsets.UTF_8));
    }
}
