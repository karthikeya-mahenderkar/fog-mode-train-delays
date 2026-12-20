package app.railbridge.data;

import app.railbridge.data.replay.ReplayDataSource;
import app.railbridge.data.replay.ReplayFile;
import app.railbridge.engine.Alert;
import app.railbridge.engine.CheckResult;
import app.railbridge.engine.JourneyMonitor;
import app.railbridge.engine.TrackerState;
import app.railbridge.engine.model.RiskState;
import app.railbridge.engine.time.SettableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** End-to-end: the demo replay must produce exactly the alerts the demo promises. */
class ReplayScenarioTest {

    record Sent(Instant at, Alert alert) { }

    @Test
    @DisplayName("Delayed-Pasila replay: AT_RISK 16:15, UNREACHABLE 16:28, MISSED only when U 8573 leaves at 16:38")
    void delayedPasilaAlerts() throws Exception {
        ReplayFile replay = ReplayFile.load(Path.of("../replays/delayed-pasila.json"));
        SettableClock clock = new SettableClock(replay.start());
        JourneyMonitor monitor = JourneyMonitor.withDefaults(new ReplayDataSource(replay, clock), clock);

        List<Sent> sent = new ArrayList<>();
        List<RiskState> rawDuringGap = new ArrayList<>();
        CheckResult at1626 = null;
        TrackerState state = TrackerState.initial();
        for (Instant t = replay.start(); !t.isAfter(replay.end()); t = t.plus(Duration.ofMinutes(1))) {
            clock.set(t);
            CheckResult r = monitor.check(replay.journey(), state);
            state = r.tracker();
            r.alert().ifPresent(a -> sent.add(new Sent(r.checkedAt(), a)));
            if (t.equals(Instant.parse("2026-12-17T16:26:00Z"))) at1626 = r;
            if (!t.isBefore(Instant.parse("2026-12-17T16:16:00Z")) && t.isBefore(Instant.parse("2026-12-17T16:20:00Z"))) {
                rawDuringGap.add(r.assessment().state());
            }
        }

        assertEquals(3, sent.size(), () -> "alerts: " + sent);
        assertEquals(Instant.parse("2026-12-17T16:15:00Z"), sent.get(0).at());
        assertEquals(RiskState.AT_RISK, sent.get(0).alert().to());
        assertEquals(Instant.parse("2026-12-17T16:28:00Z"), sent.get(1).at());
        assertEquals(RiskState.UNREACHABLE, sent.get(1).alert().to());
        assertEquals("Railbridge: U 8573 at PSL is not reachable; take E 8577 instead", sent.get(1).alert().subject());
        // MISSED only once U 8573 has actually left (16:38 UTC = 18:38 Helsinki), never before.
        assertEquals(Instant.parse("2026-12-17T16:38:00Z"), sent.get(2).at());
        assertEquals(RiskState.MISSED, sent.get(2).alert().to());
        String missedBody = sent.get(2).alert().body();
        assertTrue(missedBody.contains("Next train") && missedBody.contains(" - E 8577 leaves PSL"), missedBody);
        // 16:26: 4 min to change is under the recommended 5 but above the ~3 min minimum: no panic.
        assertEquals(Duration.ofMinutes(4), at1626.assessment().timeToChange());
        assertEquals(RiskState.AT_RISK, at1626.tracker().confirmed());
        // The 16:16-16:19 feed gap makes slack negative, but stale data alone must not say MISSED.
        assertEquals(List.of(RiskState.AT_RISK, RiskState.AT_RISK, RiskState.AT_RISK, RiskState.AT_RISK), rawDuringGap);
        assertEquals(RiskState.MISSED, state.confirmed());
    }
}
