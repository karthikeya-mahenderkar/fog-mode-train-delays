package fi.fogmode.engine.model;

/**
 * How the connection looks. Declared in order of severity, so {@link #isWorseThan}
 * can compare by ordinal.
 */
public enum RiskState {
    /** Enough time to change, with room to spare. */
    SAFE,
    /** Less than the planned change time plus a buffer: tight, but fine if you go straight there. */
    AT_RISK,
    /** Less than the minimum change time, but the connecting train has not left yet: hurry. */
    VERY_TIGHT,
    /** The connecting train has left without you, or a train is cancelled. */
    MISSED;

    public boolean isWorseThan(RiskState other) {
        return ordinal() > other.ordinal();
    }
}
