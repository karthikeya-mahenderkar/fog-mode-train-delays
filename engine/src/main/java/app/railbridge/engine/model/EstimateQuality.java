package app.railbridge.engine.model;

/** Where a stop time came from, from most to least trustworthy. */
public enum EstimateQuality {
    /** The train has actually arrived/departed: a recorded fact. */
    ACTUAL,
    /** A live forecast from the traffic system (Digitraffic {@code liveEstimateTime}). */
    LIVE_ESTIMATE,
    /** No live data at all: only the timetable. Never treated as "on time". */
    SCHEDULE_ONLY
}
