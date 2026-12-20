package app.railbridge.engine.policy;

import app.railbridge.engine.model.EstimateQuality;

import java.time.Duration;

/**
 * Turns "how much do we trust this time?" into extra safety margin.
 *
 * <ul>
 *   <li>ACTUAL: a recorded fact, no margin.</li>
 *   <li>LIVE_ESTIMATE: free while fresh, then +{@code stepMargin} per started {@code step} of
 *       age, capped at {@code cap}.</li>
 *   <li>SCHEDULE_ONLY: no live data at all. We never assume on-time, so it gets at least
 *       {@code scheduleOnlyMargin}.</li>
 * </ul>
 */
public final class StalenessPolicy {

    private final Duration freshFor;
    private final Duration step;
    private final Duration stepMargin;
    private final Duration cap;
    private final Duration scheduleOnlyMargin;
    private final Duration veryStaleAfter;

    public StalenessPolicy(Duration freshFor, Duration step, Duration stepMargin, Duration cap,
                           Duration scheduleOnlyMargin, Duration veryStaleAfter) {
        if (step.isZero() || step.isNegative()) {
            throw new IllegalArgumentException("step must be positive");
        }
        this.freshFor = freshFor;
        this.step = step;
        this.stepMargin = stepMargin;
        this.cap = cap;
        this.scheduleOnlyMargin = scheduleOnlyMargin;
        this.veryStaleAfter = veryStaleAfter;
    }

    /** Fresh for 2 min, then +1 min per 2 min of age, max 5 min; timetable-only = at least 3 min. */
    public static StalenessPolicy defaults() {
        return new StalenessPolicy(
                Duration.ofMinutes(2), Duration.ofMinutes(2), Duration.ofMinutes(1),
                Duration.ofMinutes(5), Duration.ofMinutes(3), Duration.ofMinutes(15));
    }

    public Duration marginFor(EstimateQuality quality, Duration dataAge) {
        return switch (quality) {
            case ACTUAL -> Duration.ZERO;
            case LIVE_ESTIMATE -> stepped(dataAge);
            case SCHEDULE_ONLY -> max(stepped(dataAge), scheduleOnlyMargin);
        };
    }

    public boolean isFresh(Duration dataAge) {
        return dataAge.compareTo(freshFor) <= 0;
    }

    public boolean isVeryStale(Duration dataAge) {
        return dataAge.compareTo(veryStaleAfter) > 0;
    }

    private Duration stepped(Duration age) {
        if (isFresh(age)) {
            return Duration.ZERO;
        }
        long steps = Math.ceilDiv(age.minus(freshFor).toSeconds(), step.toSeconds());
        return min(stepMargin.multipliedBy(steps), cap);
    }

    private static Duration max(Duration a, Duration b) {
        return a.compareTo(b) >= 0 ? a : b;
    }

    private static Duration min(Duration a, Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }
}
