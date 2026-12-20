package app.railbridge.engine;

import app.railbridge.engine.model.Journey;
import app.railbridge.engine.model.StopTime;
import app.railbridge.engine.model.TrainStatus;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Test fixtures: readable builders for trains. Times are "HH:mm" UTC on {@link #DAY}. */
final class Trains {

    static final LocalDate DAY = LocalDate.of(2026, 12, 17);

    /** Kerava → (R 1001) → Pasila → (U 2002) → Leppävaara. */
    static final Journey JOURNEY = new Journey("test", "KE", 1001, DAY, "PSL", 2002, DAY, "LPV");

    private Trains() {
    }

    static Instant at(String hhmm) {
        return Instant.parse(DAY + "T" + hhmm + ":00Z");
    }

    static Instant at(LocalDate day, String hhmm) {
        return Instant.parse(day + "T" + hhmm + ":00Z");
    }

    static Builder train(int number, String label) {
        return new Builder(number, label, DAY);
    }

    static final class Builder {
        private final int number;
        private final String label;
        private LocalDate day;
        private boolean cancelled;
        private Instant fetchedAt;
        private final List<Row> rows = new ArrayList<>();

        private Builder(int number, String label, LocalDate day) {
            this.number = number;
            this.label = label;
            this.day = day;
        }

        Builder departureDate(LocalDate d) { this.day = d; return this; }

        Builder dep(String station, Instant scheduled) { return row(station, StopTime.Type.DEPARTURE, scheduled); }
        Builder arr(String station, Instant scheduled) { return row(station, StopTime.Type.ARRIVAL, scheduled); }
        Builder dep(String station, String hhmm) { return dep(station, at(hhmm)); }
        Builder arr(String station, String hhmm) { return arr(station, at(hhmm)); }

        Builder est(String hhmm) { last().estimate = at(hhmm); return this; }
        Builder est(Instant t) { last().estimate = t; return this; }
        Builder actual(String hhmm) { last().actual = at(hhmm); return this; }
        Builder track(String track) { last().track = track; return this; }
        Builder rowCancelled() { last().cancelled = true; return this; }

        Builder cancelled() { this.cancelled = true; return this; }
        Builder fetchedAt(String hhmm) { this.fetchedAt = at(hhmm); return this; }
        Builder fetchedAt(Instant t) { this.fetchedAt = t; return this; }

        TrainStatus build() {
            List<StopTime> stops = rows.stream()
                    .map(r -> new StopTime(r.station, r.type, r.scheduled, r.estimate, r.actual, r.track, true, r.cancelled))
                    .toList();
            Instant fetched = fetchedAt != null ? fetchedAt : stops.getFirst().scheduled();
            return new TrainStatus(number, day, label, cancelled, stops, fetched);
        }

        private Builder row(String station, StopTime.Type type, Instant scheduled) {
            Row r = new Row();
            r.station = station;
            r.type = type;
            r.scheduled = scheduled;
            rows.add(r);
            return this;
        }

        private Row last() {
            return rows.getLast();
        }
    }

    private static final class Row {
        String station;
        StopTime.Type type;
        Instant scheduled;
        Instant estimate;
        Instant actual;
        String track;
        boolean cancelled;
    }
}
