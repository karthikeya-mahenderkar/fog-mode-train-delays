package app.railbridge.engine;

import app.railbridge.engine.model.EstimateQuality;

import java.time.Duration;

/**
 * "About 70% chance you make it": a simple, explainable estimate.
 *
 * <pre>
 * chance = Φ( (timeToChange − minimumChangeTime) / σ )
 * σ      = 0.5 min                       if leg 1 has actually arrived (a fact)
 *          1.5 min + 0.5 min × data age  for a live estimate (older data → less sure)
 *          4 min + 0.5 min × data age    with only the timetable (always less sure than live)
 * </pre>
 *
 * Φ is the standard normal distribution: the ETA is treated as "the estimate, give or take σ".
 * With exactly the minimum change time the chance is 50%, so "not reachable" (less than the
 * minimum) always shows under 50% and "tight" above, and the number never contradicts the state.
 * Shown between 5% and 95% until the connection is decided; then 100% or 0%.
 */
public final class ConnectionChance {

    static final double MIN_SHOWN = 0.05;
    static final double MAX_SHOWN = 0.95;

    private ConnectionChance() {
    }

    public static double estimate(Duration timeToChange, Duration minimum, EstimateQuality quality, Duration dataAge) {
        double marginMin = timeToChange.minus(minimum).toSeconds() / 60.0;
        double chance = normalCdf(marginMin / sigmaMinutes(quality, dataAge));
        return Math.max(MIN_SHOWN, Math.min(MAX_SHOWN, chance));
    }

    static double sigmaMinutes(EstimateQuality quality, Duration dataAge) {
        double ageMin = Math.max(0, dataAge.toSeconds() / 60.0);
        return switch (quality) {
            case ACTUAL -> 0.5;
            case LIVE_ESTIMATE -> 1.5 + 0.5 * ageMin;
            case SCHEDULE_ONLY -> 4.0 + 0.5 * ageMin;
        };
    }

    /** Φ(x), via the Abramowitz–Stegun 7.1.26 approximation of erf (error below 1.5e-7). */
    static double normalCdf(double x) {
        double z = Math.abs(x) / Math.sqrt(2);
        double t = 1 / (1 + 0.3275911 * z);
        double erf = 1 - t * (0.254829592 + t * (-0.284496736 + t * (1.421413741
                + t * (-1.453152027 + t * 1.061405429)))) * Math.exp(-z * z);
        return x >= 0 ? 0.5 * (1 + erf) : 0.5 * (1 - erf);
    }
}
