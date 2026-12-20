package app.railbridge.engine;

import app.railbridge.engine.model.RiskState;
import app.railbridge.engine.model.TrainStatus;
import app.railbridge.engine.time.SettableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static app.railbridge.engine.Trains.JOURNEY;
import static app.railbridge.engine.Trains.at;
import static app.railbridge.engine.Trains.train;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JourneyMonitorTest {

    /** In-memory data source: tests put trains in, the monitor reads them out. */
    static final class FakeSource implements TrainDataSource {
        final Map<Integer, TrainStatus> trains = new HashMap<>();

        void put(TrainStatus t) {
            trains.put(t.number(), t);
        }

        @Override
        public Optional<TrainStatus> train(int number, LocalDate date) {
            return Optional.ofNullable(trains.get(number));
        }

        @Override
        public List<TrainStatus> trainsBetween(String from, String to, Instant after, int limit) {
            List<TrainStatus> out = new ArrayList<>(trains.values());
            out.removeIf(t -> t.segment(from, to).map(s -> s.departure().best().isBefore(after)).orElse(true));
            out.sort(Comparator.comparing(t -> t.segment(from, to).orElseThrow().departure().best()));
            return out.subList(0, Math.min(limit, out.size()));
        }
    }

    private final FakeSource source = new FakeSource();
    private final SettableClock clock = new SettableClock(at("16:12"));
    private final JourneyMonitor monitor = JourneyMonitor.withDefaults(source, clock);

    private void leg1EtaAtPasila(String eta, String fetched) {
        source.put(train(1001, "R 1001")
                .dep("KE", "16:10").actual("16:10")
                .arr("PSL", "16:27").est(eta).track("7")
                .fetchedAt(fetched).build());
    }

    private void addLeg2AndAlternative() {
        source.put(train(2002, "U 2002").dep("PSL", "16:38").est("16:38").track("3")
                .arr("LPV", "16:46").est("16:46").fetchedAt("16:12").build());
        source.put(train(2006, "E 2006").dep("PSL", "16:48").est("16:48").track("3")
                .arr("LPV", "16:57").est("16:57").fetchedAt("16:12").build());
    }

    @Test
    @DisplayName("First check that is SAFE sends nothing")
    void quietWhenSafe() {
        addLeg2AndAlternative();
        leg1EtaAtPasila("16:27", "16:12");

        CheckResult r = monitor.check(JOURNEY, TrackerState.initial());

        assertEquals(RiskState.SAFE, r.tracker().confirmed());
        assertTrue(r.alert().isEmpty());
        assertTrue(r.alternative().isEmpty());
    }

    @Test
    @DisplayName("SAFE → AT_RISK sends one alert with the next train, then stays quiet")
    void alertsOnceOnChangeWithAlternative() {
        addLeg2AndAlternative();
        leg1EtaAtPasila("16:27", "16:12");
        TrackerState s = monitor.check(JOURNEY, TrackerState.initial()).tracker();

        clock.set(at("16:13"));
        leg1EtaAtPasila("16:31", "16:13");
        CheckResult r = monitor.check(JOURNEY, s);

        assertEquals(RiskState.AT_RISK, r.tracker().confirmed());
        Alert alert = r.alert().orElseThrow();
        assertEquals(RiskState.SAFE, alert.from());
        assertEquals("Railbridge: tight connection at PSL, 7 min to change", alert.subject());
        assertTrue(alert.body().contains("If you don't make it:\n - E 2006 leaves PSL at 18:48 Helsinki / 22:18 IST"),
                alert.body());
        assertTrue(alert.body().contains("U 2002 leaves PSL at 18:38 Helsinki / 22:08 IST, in 25 min (track 3)."),
                alert.body());
        assertTrue(alert.body().contains("Time to reach it after you arrive: 7 min."), alert.body());
        assertTrue(alert.body().contains(
                "We plan for 5 min here: about 3 min to change trains, plus 2 min to change platform (track 7 → 3)."),
                alert.body());
        assertTrue(alert.body().contains("vary from person to person and station to station"), alert.body());
        // Last report at 16:10, 3 min ago → 1 min of caution
        assertTrue(alert.body().contains("we added 1 min of caution"), alert.body());

        clock.set(at("16:14"));
        CheckResult again = monitor.check(JOURNEY, r.tracker());
        assertTrue(again.alert().isEmpty());
    }

    @Test
    @DisplayName("Alert near IST midnight marks the next-day time")
    void alertTimesAcrossIstMidnight() {
        // 18:20 UTC = 23:50 IST; the connection at 18:38 UTC is 00:08 IST the next day.
        clock.set(at("18:20"));
        source.put(train(1001, "R 1001").dep("KE", "18:10").actual("18:10")
                .arr("PSL", "18:27").est("18:36").track("7").fetchedAt("18:20").build());
        source.put(train(2002, "U 2002").dep("PSL", "18:38").est("18:38").track("3")
                .arr("LPV", "18:46").fetchedAt("18:20").build());

        CheckResult r = monitor.check(JOURNEY, TrackerState.initial());

        assertEquals(RiskState.UNREACHABLE, r.tracker().confirmed());
        Alert alert = r.alert().orElseThrow();
        assertEquals("Railbridge: U 2002 at PSL is not reachable", alert.subject());
        String body = alert.body();
        assertTrue(body.contains("U 2002 leaves PSL at 20:38 Helsinki / 00:08 IST (+1d), in 18 min (track 3)."), body);
        assertTrue(body.contains("You will have only about 2 min after you arrive"), body);
        assertTrue(body.contains("U 2002 has not left yet"), body);
        assertTrue(!body.toLowerCase().contains("miss"), body);
    }

    @Test
    @DisplayName("The alert explains the passenger's own extra time")
    void alertMentionsPersonalExtraTime() {
        addLeg2AndAlternative();
        leg1EtaAtPasila("16:31", "16:12");

        CheckResult r = monitor.check(JOURNEY.withExtraChangeTime(java.time.Duration.ofMinutes(2)), TrackerState.initial());

        String body = r.alert().orElseThrow().body();
        assertTrue(body.contains("We plan for 7 min here: about 3 min to change trains, "
                + "plus 2 min to change platform (track 7 → 3), plus 2 min extra you asked for."), body);
    }

    @Test
    @DisplayName("Missing train data is reported, not guessed")
    void missingDataThrows() {
        leg1EtaAtPasila("16:27", "16:12");
        assertThrows(DataUnavailableException.class, () -> monitor.check(JOURNEY, TrackerState.initial()));
    }
}
