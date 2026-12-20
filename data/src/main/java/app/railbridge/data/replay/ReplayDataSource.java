package app.railbridge.data.replay;

import app.railbridge.data.digitraffic.TrainMapper;
import app.railbridge.engine.TrainDataSource;
import app.railbridge.engine.model.Segment;
import app.railbridge.engine.model.TrainStatus;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Plays back a {@link ReplayFile}. At any clock time it serves the latest frame captured at or
 * before that time, as a live poll would have seen it. Each train's {@code fetchedAt} is the frame
 * time, so a gap in the recording looks like stale data to the engine, as it should.
 */
public final class ReplayDataSource implements TrainDataSource {

    private final ReplayFile replay;
    private final Clock clock;

    public ReplayDataSource(ReplayFile replay, Clock clock) {
        this.replay = replay;
        this.clock = clock;
    }

    @Override
    public Optional<TrainStatus> train(int number, LocalDate departureDate) {
        return currentFrame().flatMap(frame -> frame.trains().stream()
                .filter(t -> t.trainNumber() == number && t.departureDate().equals(departureDate))
                .findFirst()
                .map(t -> TrainMapper.toStatus(t, frame.capturedAt())));
    }

    @Override
    public List<TrainStatus> trainsBetween(String from, String to, Instant after, int limit) {
        return currentFrame().map(frame -> frame.trains().stream()
                        .map(t -> TrainMapper.toStatus(t, frame.capturedAt()))
                        .filter(t -> t.segment(from, to)
                                .map(s -> !s.departure().best().isBefore(after))
                                .orElse(false))
                        .sorted(Comparator.comparing((TrainStatus t) -> departure(t, from, to)))
                        .limit(limit)
                        .toList())
                .orElse(List.of());
    }

    /** The frame a poll at the current clock time would have seen. */
    public Optional<ReplayFile.Frame> currentFrame() {
        Instant now = clock.instant();
        ReplayFile.Frame latest = null;
        for (ReplayFile.Frame f : replay.frames()) {
            if (f.capturedAt().isAfter(now)) break;
            latest = f;
        }
        return Optional.ofNullable(latest);
    }

    private static Instant departure(TrainStatus t, String from, String to) {
        return t.segment(from, to).map(Segment::departure).orElseThrow().best();
    }
}
