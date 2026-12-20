package app.railbridge.engine;

import app.railbridge.engine.model.RiskState;
import app.railbridge.engine.policy.RiskThresholds;

/**
 * Stops alerts from flip-flopping when estimates jitter around a threshold.
 *
 * <ul>
 *   <li><b>Worse news is believed at once</b>: a late warning is worse than an extra one.</li>
 *   <li><b>Better news needs proof</b>: it must hold for N consecutive checks, and going back to
 *       SAFE needs slack of at least {@code safeRecoveryAt} (5 min), not just {@code atRiskBelow}
 *       (3 min). Slack that wobbles between 2 and 4 minutes therefore stays AT_RISK.</li>
 * </ul>
 */
public final class HysteresisFilter {

    private final RiskThresholds thresholds;

    public HysteresisFilter(RiskThresholds thresholds) {
        this.thresholds = thresholds;
    }

    public TrackerState next(TrackerState previous, Assessment assessment) {
        RiskState raw = assessment.state();
        if (previous.isInitial()) {
            return TrackerState.confirmed(raw);
        }
        RiskState current = previous.confirmed();

        if (raw.isWorseThan(current)) {
            return TrackerState.confirmed(raw);
        }

        // Inside the hysteresis band, "SAFE" is not yet safe enough to recover to.
        RiskState target = (raw == RiskState.SAFE
                && assessment.slack().compareTo(thresholds.safeRecoveryAt()) < 0)
                ? RiskState.AT_RISK
                : raw;

        if (!current.isWorseThan(target)) {
            return TrackerState.confirmed(current); // no improvement: clear any pending one
        }

        int count = (target == previous.pending()) ? previous.pendingCount() + 1 : 1;
        return count >= thresholds.checksToConfirmImprovement()
                ? TrackerState.confirmed(target)
                : new TrackerState(current, target, count);
    }
}
