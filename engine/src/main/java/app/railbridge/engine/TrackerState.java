package app.railbridge.engine;

import app.railbridge.engine.model.RiskState;

/**
 * What we remember between checks (in Phase 2 this is one DynamoDB item per journey).
 *
 * @param confirmed    the state the user was last told about; null before the first check
 * @param pending      an improvement we have seen but not yet confirmed; null if none
 * @param pendingCount how many consecutive checks have shown {@code pending}
 */
public record TrackerState(RiskState confirmed, RiskState pending, int pendingCount) {

    public static TrackerState initial() {
        return new TrackerState(null, null, 0);
    }

    public static TrackerState confirmed(RiskState state) {
        return new TrackerState(state, null, 0);
    }

    public boolean isInitial() {
        return confirmed == null;
    }
}
