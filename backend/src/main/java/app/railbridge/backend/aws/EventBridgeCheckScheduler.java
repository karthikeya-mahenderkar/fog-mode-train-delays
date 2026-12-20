package app.railbridge.backend.aws;

import app.railbridge.backend.core.CheckScheduler;
import software.amazon.awssdk.services.scheduler.SchedulerClient;
import software.amazon.awssdk.services.scheduler.model.ActionAfterCompletion;
import software.amazon.awssdk.services.scheduler.model.FlexibleTimeWindowMode;
import software.amazon.awssdk.services.scheduler.model.ResourceNotFoundException;

import java.time.Instant;

/**
 * One EventBridge Scheduler schedule per journey: {@code rate(1 minute)} from {@code from} to
 * {@code until}, invoking the check Lambda with {@code {"journeyId": "..."}}. When the end date
 * passes, the scheduler deletes the schedule itself ({@code ActionAfterCompletion DELETE}); the
 * check Lambda deletes it earlier once the trip is over.
 */
public final class EventBridgeCheckScheduler implements CheckScheduler {

    private final SchedulerClient scheduler;
    private final String group;
    private final String checkFunctionArn;
    private final String roleArn;

    public EventBridgeCheckScheduler(SchedulerClient scheduler, String group, String checkFunctionArn,
                                     String roleArn) {
        this.scheduler = scheduler;
        this.group = group;
        this.checkFunctionArn = checkFunctionArn;
        this.roleArn = roleArn;
    }

    @Override
    public void schedule(String journeyId, Instant from, Instant until) {
        scheduler.createSchedule(b -> b.name(name(journeyId))
                .groupName(group)
                .scheduleExpression("rate(1 minute)")
                .startDate(from)
                .endDate(until)
                .flexibleTimeWindow(w -> w.mode(FlexibleTimeWindowMode.OFF))
                .actionAfterCompletion(ActionAfterCompletion.DELETE)
                .target(t -> t.arn(checkFunctionArn)
                        .roleArn(roleArn)
                        .input("{\"journeyId\":\"" + journeyId + "\"}")
                        // a missed tick is not worth retrying: the next one is a minute away
                        .retryPolicy(r -> r.maximumRetryAttempts(0).maximumEventAgeInSeconds(60))));
    }

    @Override
    public void cancel(String journeyId) {
        try {
            scheduler.deleteSchedule(b -> b.name(name(journeyId)).groupName(group));
        } catch (ResourceNotFoundException e) {
            // already gone
        }
    }

    static String name(String journeyId) {
        return "journey-" + journeyId;
    }
}
