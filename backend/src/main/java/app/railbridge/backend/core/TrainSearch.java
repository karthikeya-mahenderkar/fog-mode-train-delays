package app.railbridge.backend.core;

import app.railbridge.engine.TrainDataSource;
import app.railbridge.engine.model.Segment;
import app.railbridge.engine.model.TrainStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * "Which trains go from A to B soon?", so the passenger picks trains from a list instead of
 * typing train numbers.
 */
public final class TrainSearch {

    static final int MAX_RESULTS = 8;
    private static final Pattern STATION = Pattern.compile("^\\p{Lu}{1,6}$");

    private final TrainDataSource trains;
    private final Clock clock;

    public TrainSearch(TrainDataSource trains, Clock clock) {
        this.trains = trains;
        this.clock = clock;
    }

    /** Trains leaving {@code from} at or after {@code after} (default: now) that stop at {@code to}. */
    public List<TrainOption> between(String from, String to, Instant after) {
        String a = code(from);
        String b = code(to);
        if (a.equals(b)) {
            throw new InvalidRequestException("Pick two different stations.");
        }
        Instant start = after != null ? after : clock.instant();
        if (Duration.between(clock.instant(), start).abs().compareTo(Duration.ofDays(2)) > 0) {
            throw new InvalidRequestException("Search within the next 2 days.");
        }
        return trains.trainsBetween(a, b, start, MAX_RESULTS * 2).stream()
                .map(t -> option(t, a, b))
                .flatMap(Optional::stream)
                .filter(o -> !o.departure().isBefore(start))
                .sorted(Comparator.comparing(TrainOption::departure))
                .limit(MAX_RESULTS)
                .toList();
    }

    private static Optional<TrainOption> option(TrainStatus t, String from, String to) {
        return t.segment(from, to).map((Segment s) -> new TrainOption(
                t.number(), t.label(), t.departureDate().toString(),
                s.departure().scheduled(), s.departure().best(), s.arrival().best(),
                s.departure().track(), s.arrival().track(),
                Math.max(0, Math.floorDiv(Duration.between(s.departure().scheduled(), s.departure().best()).toSeconds(), 60)),
                t.cancelled() || s.departure().cancelled() || s.arrival().cancelled()));
    }

    private static String code(String raw) {
        String s = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!STATION.matcher(s).matches()) {
            throw new InvalidRequestException("Use station codes such as PSL (Pasila).");
        }
        return s;
    }
}
