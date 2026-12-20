package app.railbridge.backend.aws;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.scheduler.SchedulerClient;
import software.amazon.awssdk.services.scheduler.model.ActionAfterCompletion;
import software.amazon.awssdk.services.scheduler.model.CreateScheduleRequest;
import software.amazon.awssdk.services.scheduler.model.CreateScheduleResponse;
import software.amazon.awssdk.services.scheduler.model.DeleteScheduleRequest;
import software.amazon.awssdk.services.scheduler.model.FlexibleTimeWindowMode;
import software.amazon.awssdk.services.scheduler.model.ResourceNotFoundException;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

class EventBridgeCheckSchedulerTest {

    private final RecordingClient rec = new RecordingClient();
    private final EventBridgeCheckScheduler scheduler = new EventBridgeCheckScheduler(
            rec.create(SchedulerClient.class, req -> {
                if (req instanceof DeleteScheduleRequest d && d.name().endsWith("gone")) {
                    throw ResourceNotFoundException.builder().message("gone").build();
                }
                return req instanceof CreateScheduleRequest ? CreateScheduleResponse.builder().build() : null;
            }), "fog-mode-checks", "arn:check", "arn:role");

    @Test
    @DisplayName("One schedule per journey: every minute in the window, deletes itself, no retries")
    void create() {
        Instant from = Instant.parse("2026-12-17T16:05:00Z");
        Instant until = Instant.parse("2026-12-17T19:38:00Z");
        scheduler.schedule("abc", from, until);

        CreateScheduleRequest c = rec.last(CreateScheduleRequest.class);
        assertEquals("journey-abc", c.name());
        assertEquals("fog-mode-checks", c.groupName());
        assertEquals("rate(1 minute)", c.scheduleExpression());
        assertEquals(from, c.startDate());
        assertEquals(until, c.endDate());
        assertEquals(FlexibleTimeWindowMode.OFF, c.flexibleTimeWindow().mode());
        assertEquals(ActionAfterCompletion.DELETE, c.actionAfterCompletion());
        assertEquals("arn:check", c.target().arn());
        assertEquals("arn:role", c.target().roleArn());
        assertEquals("{\"journeyId\":\"abc\"}", c.target().input());
        assertEquals(0, c.target().retryPolicy().maximumRetryAttempts());
    }

    @Test
    @DisplayName("Cancelling a schedule that is already gone is fine")
    void cancel() {
        scheduler.cancel("abc");
        assertEquals("journey-abc", rec.last(DeleteScheduleRequest.class).name());
        assertDoesNotThrow(() -> scheduler.cancel("gone"));
    }
}
