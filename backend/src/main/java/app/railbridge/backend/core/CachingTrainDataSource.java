package app.railbridge.backend.core;

import app.railbridge.engine.TrainDataSource;
import app.railbridge.engine.model.TrainStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Remembers answers for a few minutes, so the same train or search is not fetched twice in a row:
 * two journeys on one train share a call, and the "next trains" search is reused between checks.
 * Used for RailRadar, whose free plan has only 500 calls a month. (In Lambda the cache lives as
 * long as the container stays warm, so it saves most repeats but not all.)
 */
public final class CachingTrainDataSource implements TrainDataSource {

    private record Entry<T>(T value, Instant at) {
    }

    private final TrainDataSource source;
    private final Clock clock;
    private final Duration trainTtl;
    private final Duration searchTtl;
    private final Map<String, Entry<Optional<TrainStatus>>> trains = new ConcurrentHashMap<>();
    private final Map<String, Entry<List<TrainStatus>>> searches = new ConcurrentHashMap<>();

    public CachingTrainDataSource(TrainDataSource source, Clock clock, Duration trainTtl, Duration searchTtl) {
        this.source = source;
        this.clock = clock;
        this.trainTtl = trainTtl;
        this.searchTtl = searchTtl;
    }

    @Override
    public Optional<TrainStatus> train(int number, LocalDate date) {
        return cached(trains, number + "@" + date, trainTtl, () -> source.train(number, date));
    }

    /** Searches are keyed to the quarter hour of {@code after}; callers filter by exact time themselves. */
    @Override
    public List<TrainStatus> trainsBetween(String from, String to, Instant after, int limit) {
        Instant slot = after.truncatedTo(ChronoUnit.HOURS)
                .plus(Duration.ofMinutes(15L * (after.atZone(java.time.ZoneOffset.UTC).getMinute() / 15)));
        return cached(searches, from + ">" + to + "@" + slot + "#" + limit, searchTtl,
                () -> source.trainsBetween(from, to, slot, limit));
    }

    private <T> T cached(Map<String, Entry<T>> map, String key, Duration ttl, Supplier<T> load) {
        Instant now = clock.instant();
        Entry<T> e = map.get(key);
        if (e != null && Duration.between(e.at(), now).compareTo(ttl) < 0) {
            return e.value();
        }
        T value = load.get();
        map.put(key, new Entry<>(value, now));
        if (map.size() > 500) { // small, simple bound: drop old entries
            map.entrySet().removeIf(x -> Duration.between(x.getValue().at(), now).compareTo(ttl) >= 0);
        }
        return value;
    }
}
