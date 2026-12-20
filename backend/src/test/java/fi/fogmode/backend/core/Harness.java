package fi.fogmode.backend.core;

import fi.fogmode.data.replay.ReplayDataSource;
import fi.fogmode.data.replay.ReplayFile;
import fi.fogmode.engine.JourneyMonitor;
import fi.fogmode.engine.TrainDataSource;
import fi.fogmode.engine.time.SettableClock;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The whole backend wired to fakes and the delayed-Pasila replay (R 9671 KE→PSL, then U 8573
 * PSL→LPV on 2026-12-17; the replay runs 16:05–16:40 UTC).
 */
public final class Harness {

    public static final LocalDate DAY = LocalDate.of(2026, 12, 17);
    public static final String EMAIL = "passenger@example.com";

    public final ReplayFile replay;
    public final SettableClock clock;
    public final Fakes.Store store = new Fakes.Store();
    public final Fakes.Notifier notifier = new Fakes.Notifier();
    public final Fakes.Scheduler scheduler = new Fakes.Scheduler();
    public final JourneyService journeys;
    public final CheckService checks;
    public final TrainSearch trainSearch;

    public Harness() {
        this(null);
    }

    /** @param source null for the replay, or another data source */
    public Harness(TrainDataSource source) {
        try {
            replay = ReplayFile.load(Path.of("../replays/delayed-pasila.json"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        clock = new SettableClock(replay.start());
        TrainDataSource trains = source != null ? source : new ReplayDataSource(replay, clock);
        AtomicInteger n = new AtomicInteger();
        journeys = new JourneyService(trains, store, notifier, scheduler, clock,
                () -> String.format("00000000-0000-0000-0000-%012d", n.incrementAndGet()));
        checks = new CheckService(store, notifier, scheduler, JourneyMonitor.withDefaults(trains, clock), clock);
        trainSearch = new TrainSearch(trains, clock);
    }

    public static RegistrationRequest request() {
        return new RegistrationRequest(EMAIL, "KE", 9671, "PSL", 8573, "LPV", DAY, null, null);
    }

    public JourneyRecord register() {
        return journeys.register(request());
    }

    public static Instant at(String hhmm) {
        return Instant.parse(DAY + "T" + hhmm + ":00Z");
    }
}
