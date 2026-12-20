package app.railbridge.engine.model;

/**
 * How the connection looks. Declared in order of severity, so {@link #isWorseThan}
 * can compare by ordinal.
 */
public enum RiskState {
    /** Enough time to change, with room to spare. */
    SAFE,
    /** Less than the planned change time plus a buffer: tight, but fine if you go straight there. */
    AT_RISK,
    /**
     * Leg 1 arrives too late to change: its ETA plus the minimum change time is after the connecting
     * train's departure. That train has not left yet (it could still be held or run late), so this
     * is "not reachable", not "missed"; we suggest the next trains you can catch instead.
     */
    UNREACHABLE,
    /** The connecting train has left without you, or a train is cancelled. */
    MISSED;

    public boolean isWorseThan(RiskState other) {
        return ordinal() > other.ordinal();
    }
}
