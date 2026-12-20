package app.railbridge.backend.core;

import app.railbridge.data.digitraffic.DigitrafficException;
import app.railbridge.engine.TrainDataSource;
import app.railbridge.engine.model.RiskState;
import app.railbridge.engine.model.TrainStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static app.railbridge.backend.core.Harness.at;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CheckServiceTest {

    private final Harness h = new Harness();

    /** Runs the scheduled check every minute from now until {@code until} (inclusive). */
    private List<CheckService.Report> runUntil(String id, String until) {
        List<CheckService.Report> reports = new ArrayList<>();
        for (Instant t = h.clock.instant(); !t.isAfter(at(until)); t = t.plus(Duration.ofMinutes(1))) {
            h.clock.set(t);
            reports.add(h.checks.run(id));
        }
        return reports;
    }

    @Test
    @DisplayName("Replay through the backend: AT_RISK 16:15, UNREACHABLE 16:28, MISSED 16:38, then the schedule is removed")
    void fullReplay() {
        JourneyRecord r = h.register();

        List<CheckService.Report> reports = runUntil(r.id(), "16:40");

        // The state shown on the page changes exactly three times.
        List<String> changes = new ArrayList<>();
        RiskState last = null;
        for (int i = 0; i < reports.size(); i++) {
            RiskState s = reports.get(i).state();
            if (s != null && s != last && s != RiskState.SAFE) changes.add(at("16:05").plus(Duration.ofMinutes(i)) + " " + s);
            if (s != null) last = s;
        }
        assertEquals(List.of(at("16:15") + " AT_RISK", at("16:28") + " UNREACHABLE", at("16:38") + " MISSED"), changes);

        CheckService.Report at1638 = reports.get(33); // 16:05 + 33 min
        assertEquals(CheckService.Outcome.FINISHED, at1638.outcome());
        assertEquals(CheckService.Outcome.NOT_ACTIVE, reports.get(34).outcome());

        JourneyRecord stored = h.store.items.get(r.id());
        assertEquals(JourneyStatus.FINISHED, stored.status());
        assertEquals("E 8577", stored.lastCheck().alternative());
        // The "what changed" feed: the first check, then only meaningful changes, ending with MISSED.
        assertEquals(RiskState.SAFE, stored.history().getFirst().state());
        assertEquals(RiskState.MISSED, stored.history().getLast().state());
        assertTrue(stored.history().size() >= 4 && stored.history().size() < reports.size(),
                "history: " + stored.history().size());
        assertTrue(h.scheduler.schedules.isEmpty());
    }

    @Test
    @DisplayName("No train data: keep the previous state, say why, try again next minute")
    void dataUnavailable() {
        FlakySource flaky = new FlakySource();
        Harness f = new Harness(flaky);
        flaky.delegate = new app.railbridge.data.replay.ReplayDataSource(f.replay, f.clock);
        JourneyRecord r = f.register();
        f.clock.set(at("16:15"));
        assertEquals(RiskState.AT_RISK, f.checks.run(r.id()).state());

        flaky.down = true;
        f.clock.set(at("16:16"));
        CheckService.Report report = f.checks.run(r.id());

        assertEquals(CheckService.Outcome.DATA_UNAVAILABLE, report.outcome());
        JourneyRecord stored = f.store.items.get(r.id());
        assertEquals(RiskState.AT_RISK, stored.tracker().confirmed());
        assertEquals(RiskState.AT_RISK, stored.lastCheck().state());
        assertTrue(stored.lastCheck().note().startsWith("No fresh train data"));
        assertEquals(JourneyStatus.ACTIVE, stored.status());
    }

    @Test
    @DisplayName("A stopped or unknown journey just removes its schedule")
    void notActive() {
        JourneyRecord r = h.register();
        h.journeys.stop(r.id());
        assertEquals(CheckService.Outcome.NOT_ACTIVE, h.checks.run(r.id()).outcome());
        assertEquals(CheckService.Outcome.NOT_ACTIVE, h.checks.run("unknown").outcome());
        assertTrue(h.scheduler.cancelled.contains("unknown"));
    }

    @Test
    @DisplayName("After the monitoring window: FINISHED, no train data needed")
    void windowEnded() {
        JourneyRecord r = h.register();
        h.clock.set(r.monitorUntil().plusSeconds(60));
        assertEquals(CheckService.Outcome.FINISHED, h.checks.run(r.id()).outcome());
        assertEquals(JourneyStatus.FINISHED, h.store.items.get(r.id()).status());
        assertFalse(h.scheduler.schedules.containsKey(r.id()));
    }

    @Test
    @DisplayName("A save that loses a race is reported, and the schedule is kept for the next tick")
    void conflict() {
        JourneyRecord r = h.register();
        h.store.failNextSave = true;
        assertEquals(CheckService.Outcome.CONFLICT, h.checks.run(r.id()).outcome());
        assertTrue(h.scheduler.schedules.containsKey(r.id()));
        assertEquals(CheckService.Outcome.CHECKED, h.checks.run(r.id()).outcome());
    }

    /** Delegates to the replay, or fails like Digitraffic being down. */
    static final class FlakySource implements TrainDataSource {
        TrainDataSource delegate;
        boolean down;

        @Override
        public Optional<TrainStatus> train(int number, LocalDate date) {
            if (down) throw new DigitrafficException("HTTP 503");
            return delegate.train(number, date);
        }

        @Override
        public List<TrainStatus> trainsBetween(String from, String to, Instant after, int limit) {
            if (down) throw new DigitrafficException("HTTP 503");
            return delegate.trainsBetween(from, to, after, limit);
        }
    }
}
