package app.railbridge.backend.core;

/** Lifecycle of a registered journey. */
public enum JourneyStatus {
    /** Being checked every minute. */
    ACTIVE,
    /** Leg 2 has left (or a train was cancelled), or the monitoring window ran out. */
    FINISHED,
    /** The passenger stopped it. */
    STOPPED
}
