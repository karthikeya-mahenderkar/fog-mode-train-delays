package app.railbridge.engine.model;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A snapshot of one train as seen by a data source at {@code fetchedAt}.
 *
 * @param departureDate the train's departure date at its origin, in the country's local time
 *                      (Digitraffic and RailRadar both identify a run by number + this date)
 * @param label         human-readable name, e.g. "P 8652" or "IC 27"
 * @param stops         timetable rows in running order
 * @param reportedAt    when the source last heard from the train between stations (e.g. a GPS
 *                      position), or null if it only reports at stations (Digitraffic)
 */
public record TrainStatus(
        int number,
        LocalDate departureDate,
        String label,
        boolean cancelled,
        List<StopTime> stops,
        Instant fetchedAt,
        Instant reportedAt) {

    public TrainStatus {
        Objects.requireNonNull(departureDate, "departureDate");
        Objects.requireNonNull(fetchedAt, "fetchedAt");
        stops = List.copyOf(stops);
        if (stops.isEmpty()) {
            throw new IllegalArgumentException("train " + number + " has no timetable rows");
        }
    }

    /** A train whose source only reports at stations. */
    public TrainStatus(int number, LocalDate departureDate, String label, boolean cancelled,
                       List<StopTime> stops, Instant fetchedAt) {
        this(number, departureDate, label, cancelled, stops, fetchedAt, null);
    }

    /**
     * Finds the ride from {@code from} to {@code to}: the first passenger departure at {@code from}
     * followed by a passenger arrival at {@code to}. Searching in running order handles ring lines
     * (e.g. Helsinki P/I trains) that call at the same station twice.
     */
    public Optional<Segment> segment(String from, String to) {
        for (int i = 0; i < stops.size(); i++) {
            StopTime dep = stops.get(i);
            if (dep.type() != StopTime.Type.DEPARTURE || !dep.passengerStop() || !dep.station().equals(from)) {
                continue;
            }
            for (int j = i + 1; j < stops.size(); j++) {
                StopTime arr = stops.get(j);
                if (arr.type() == StopTime.Type.ARRIVAL && arr.passengerStop() && arr.station().equals(to)) {
                    return Optional.of(new Segment(this, dep, arr));
                }
            }
        }
        return Optional.empty();
    }

    /** The most recent moment the train reported its real position (latest actual time or position report). */
    public Optional<Instant> lastReportedAt() {
        Optional<Instant> atStations = stops.stream()
                .map(StopTime::actual)
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder());
        if (reportedAt == null) {
            return atStations;
        }
        return Optional.of(atStations.filter(t -> t.isAfter(reportedAt)).orElse(reportedAt));
    }

    /**
     * How old our knowledge of this train is at {@code now}.
     *
     * <p>Two things make data old: our snapshot itself is old (a failed or skipped poll), or the
     * train has not reported a position for a while (a patchy feed). We take the worse of the two.
     * A train that has not yet started has nothing to report, so only snapshot age counts.
     */
    public Duration dataAge(Instant now) {
        Duration sinceFetch = nonNegative(Duration.between(fetchedAt, now));
        Instant firstDeparture = stops.getFirst().scheduled();
        Instant evidence = lastReportedAt().orElse(null);
        if (evidence == null) {
            if (now.isBefore(firstDeparture)) {
                return sinceFetch;
            }
            evidence = firstDeparture; // should be running, yet no reports at all
        }
        Duration sinceReport = nonNegative(Duration.between(evidence, now));
        return sinceFetch.compareTo(sinceReport) >= 0 ? sinceFetch : sinceReport;
    }

    private static Duration nonNegative(Duration d) {
        return d.isNegative() ? Duration.ZERO : d;
    }
}
