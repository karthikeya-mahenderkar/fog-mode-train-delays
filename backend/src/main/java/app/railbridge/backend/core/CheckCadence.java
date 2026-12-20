package app.railbridge.backend.core;

import java.time.Duration;
import java.time.Instant;

/**
 * How often to check a journey. Finland: every minute (Digitraffic is free and unlimited).
 * India: as few calls as possible, because RailRadar's free plan allows 500 a month:
 *
 * <pre>
 * more than 2 h before train A reaches the change station   every hour (e.g. a late train, whose
 *                                                           window opened at the scheduled time)
 * 2 h – 45 min before                                        every 15 min
 * last 45 min, and until train B leaves                      every 5 min
 * </pre>
 *
 * The page never calls RailRadar: it shows the latest check. A check that failed counts too, so
 * an outage is not retried every minute.
 */
public final class CheckCadence {

    static final Duration FAR = Duration.ofHours(2);
    static final Duration NEAR = Duration.ofMinutes(45);
    static final Duration HOURLY = Duration.ofHours(1);
    static final Duration SLOW = Duration.ofMinutes(15);
    static final Duration FAST = Duration.ofMinutes(5);
    /** The scheduler ticks once a minute and not exactly on time. */
    private static final Duration TOLERANCE = Duration.ofSeconds(30);

    private CheckCadence() {
    }

    /** @param leg1Eta when train A is expected at the change station (latest estimate or timetable) */
    public static boolean due(Country country, Instant lastCheck, Instant leg1Eta, Instant now) {
        if (country.checkEveryMinute() || lastCheck == null) {
            return true;
        }
        Duration untilArrival = Duration.between(now, leg1Eta);
        Duration every = untilArrival.compareTo(FAR) > 0 ? HOURLY
                : untilArrival.compareTo(NEAR) > 0 ? SLOW : FAST;
        return Duration.between(lastCheck, now).plus(TOLERANCE).compareTo(every) >= 0;
    }
}
