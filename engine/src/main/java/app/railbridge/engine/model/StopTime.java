package app.railbridge.engine.model;

import java.time.Instant;
import java.util.Objects;

/**
 * One arrival or departure of a train at a station. All times are UTC {@link Instant}s.
 *
 * @param liveEstimate  may be null (no forecast available)
 * @param actual        may be null (has not happened yet)
 * @param track         platform/track; null when unknown (blank values are normalised to null)
 * @param passengerStop true if passengers can board/alight here (false for pass-through rows)
 */
public record StopTime(
        String station,
        Type type,
        Instant scheduled,
        Instant liveEstimate,
        Instant actual,
        String track,
        boolean passengerStop,
        boolean cancelled) {

    public enum Type { ARRIVAL, DEPARTURE }

    public StopTime {
        Objects.requireNonNull(station, "station");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(scheduled, "scheduled");
        track = (track == null || track.isBlank()) ? null : track.strip();
    }

    /** Best available time: actual, else live estimate, else timetable. */
    public Instant best() {
        if (actual != null) return actual;
        if (liveEstimate != null) return liveEstimate;
        return scheduled;
    }

    public EstimateQuality quality() {
        if (actual != null) return EstimateQuality.ACTUAL;
        if (liveEstimate != null) return EstimateQuality.LIVE_ESTIMATE;
        return EstimateQuality.SCHEDULE_ONLY;
    }

    public boolean hasKnownTrack() {
        return track != null;
    }
}
