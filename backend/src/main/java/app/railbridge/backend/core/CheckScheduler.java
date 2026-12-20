package app.railbridge.backend.core;

import java.time.Instant;

/** Runs the check for a journey every minute between two times (EventBridge Scheduler in AWS). */
public interface CheckScheduler {

    void schedule(String journeyId, Instant from, Instant until);

    /** Stops the checks. Does nothing if there is no such schedule (e.g. it already ended). */
    void cancel(String journeyId);
}
