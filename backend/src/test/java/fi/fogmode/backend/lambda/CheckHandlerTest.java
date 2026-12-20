package fi.fogmode.backend.lambda;

import fi.fogmode.backend.core.Harness;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CheckHandlerTest {

    @Test
    @DisplayName("The scheduler's {\"journeyId\": ...} event runs one check")
    void runsCheck() throws Exception {
        Harness h = new Harness();
        String id = h.register().id();
        h.notifier.confirmedEmails.add(Harness.EMAIL);
        h.clock.set(Harness.at("16:15"));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new CheckHandler(h.checks).handleRequest(new ByteArrayInputStream(
                ("{\"journeyId\":\"" + id + "\"}").getBytes(StandardCharsets.UTF_8)), out, null);

        String report = out.toString(StandardCharsets.UTF_8);
        assertTrue(report.contains("\"outcome\":\"CHECKED\""), report);
        assertTrue(report.contains("\"state\":\"AT_RISK\""), report);
        assertTrue(!report.contains(Harness.EMAIL), "never the email address");
        assertEquals(1, h.notifier.sent.size());
    }
}
