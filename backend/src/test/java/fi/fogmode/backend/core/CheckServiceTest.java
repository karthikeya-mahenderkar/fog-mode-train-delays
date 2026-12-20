package fi.fogmode.backend.core;

import fi.fogmode.data.digitraffic.DigitrafficException;
import fi.fogmode.engine.TrainDataSource;
import fi.fogmode.engine.model.RiskState;
import fi.fogmode.engine.model.TrainStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static fi.fogmode.backend.core.Harness.EMAIL;
import static fi.fogmode.backend.core.Harness.at;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
    @DisplayName("Replay through the backend: 3 emails (16:15, 16:28, 16:38), then the schedule is removed")
    void fullReplay() {
        JourneyRecord r = h.register();
        h.notifier.confirmedEmails.add(EMAIL);

        List<CheckService.Report> reports = runUntil(r.id(), "16:40");

        assertEquals(3, h.notifier.sent.size(), () -> "sent: " + h.notifier.sent);
        h.notifier.sent.forEach(s -> assertEquals(EMAIL, s.email()));
        assertEquals(RiskState.AT_RISK, h.notifier.sent.get(0).alert().to());
        assertEquals("Fog Mode: hurry at PSL, U 8573 leaves in 10 min", h.notifier.sent.get(1).alert().subject());
        assertEquals(RiskState.MISSED, h.notifier.sent.get(2).alert().to());

        CheckService.Report at1638 = reports.get(33); // 16:05 + 33 min
        assertEquals(CheckService.Outcome.FINISHED, at1638.outcome());
        assertEquals(RiskState.MISSED, at1638.state());
        assertTrue(at1638.alertSubject().startsWith("Fog Mode: U 8573 has left PSL"));
        assertEquals(CheckService.Outcome.NOT_ACTIVE, reports.get(34).outcome());

        JourneyRecord stored = h.store.items.get(r.id());
        assertEquals(JourneyStatus.FINISHED, stored.status());
        assertTrue(stored.emailConfirmed());
        assertEquals("E 8577", stored.lastCheck().alternative());
        assertEquals(at1638.alertSubject(), stored.lastCheck().lastAlertSubject());
        assertTrue(h.scheduler.schedules.isEmpty());
    }

    @Test
    @DisplayName("Until the email is confirmed, nothing is sent and the state is held; then the current state is sent")
    void heldUntilConfirmed() {
        JourneyRecord r = h.register();

        List<CheckService.Report> before = runUntil(r.id(), "16:20");
        assertTrue(h.notifier.sent.isEmpty());
        assertTrue(before.stream().allMatch(x -> x.outcome() == CheckService.Outcome.HELD_UNCONFIRMED));
        JourneyRecord held = h.store.items.get(r.id());
        assertTrue(held.tracker().isInitial(), "tracker not advanced while unconfirmed");
        assertEquals(RiskState.AT_RISK, held.lastCheck().state(), "but the status page shows the situation");
        assertEquals(CheckService.HELD_NOTE, held.lastCheck().note());

        h.notifier.confirmedEmails.add(EMAIL);
        h.clock.set(at("16:21"));
        CheckService.Report first = h.checks.run(r.id());
        assertEquals(CheckService.Outcome.CHECKED, first.outcome());
        assertEquals(1, h.notifier.sent.size());
        assertNull(h.notifier.sent.getFirst().alert().from(), "first alert, not a 'change' they never saw");
        assertEquals(RiskState.AT_RISK, h.notifier.sent.getFirst().alert().to());
        assertNull(h.store.items.get(r.id()).lastCheck().note());
    }

    @Test
    @DisplayName("No train data: keep the previous state, say why, try again next minute")
    void dataUnavailable() {
        FlakySource flaky = new FlakySource();
        Harness f = new Harness(flaky);
        flaky.delegate = new fi.fogmode.data.replay.ReplayDataSource(f.replay, f.clock);
        JourneyRecord r = f.register();
        f.notifier.confirmedEmails.add(EMAIL);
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
        assertEquals(1, f.notifier.sent.size());
    }

    @Test
    @DisplayName("A stopped or unknown journey just removes its schedule")
    void notActive() {
        JourneyRecord r = h.register();
        h.journeys.stop(r.id());
        assertEquals(CheckService.Outcome.NOT_ACTIVE, h.checks.run(r.id()).outcome());
        assertEquals(CheckService.Outcome.NOT_ACTIVE, h.checks.run("unknown").outcome());
        assertTrue(h.scheduler.cancelled.contains("unknown"));
        assertTrue(h.notifier.sent.isEmpty());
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
        assertEquals(CheckService.Outcome.HELD_UNCONFIRMED, h.checks.run(r.id()).outcome());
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
