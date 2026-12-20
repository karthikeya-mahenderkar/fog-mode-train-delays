package app.railbridge.engine;

import app.railbridge.engine.model.EstimateQuality;
import app.railbridge.engine.model.Journey;
import app.railbridge.engine.model.RiskState;
import app.railbridge.engine.model.TrainStatus;
import app.railbridge.engine.model.WeatherCaution;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDate;

import static app.railbridge.engine.Trains.JOURNEY;
import static app.railbridge.engine.Trains.at;
import static app.railbridge.engine.Trains.train;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Scenario: R 1001 Kerava → Pasila (track 7), change to U 2002 Pasila (track 3) 16:38 → Leppävaara.
 * Transfer at PSL = 3 min base + 2 min for a different platform = 5 min.
 * Unless a test says otherwise, R 1001 left Kerava at 16:10 and "now" is 16:12, so data is fresh.
 */
class RiskEvaluatorTest {

    private final RiskEvaluator evaluator = RiskEvaluator.withDefaults();

    private static Trains.Builder leg1(String etaAtPasila) {
        return train(1001, "R 1001")
                .dep("KE", "16:10").actual("16:10").track("2")
                .arr("PSL", "16:27").est(etaAtPasila).track("7")
                .dep("PSL", "16:28").est(etaAtPasila)
                .arr("HKI", "16:32")
                .fetchedAt("16:12");
    }

    private static Trains.Builder leg2() {
        return train(2002, "U 2002")
                .dep("PSL", "16:38").est("16:38").track("3")
                .arr("LPV", "16:46").est("16:46")
                .fetchedAt("16:12");
    }

    private Assessment evaluateAt(String now, TrainStatus leg1, TrainStatus leg2) {
        return evaluator.evaluate(JOURNEY, leg1, leg2, at(now));
    }

    @Test
    @DisplayName("Comfortable: on time, 11 min gap - 5 min transfer = 6 min slack → SAFE")
    void comfortableConnection() {
        Assessment a = evaluateAt("16:12", leg1("16:27").build(), leg2().build());

        assertEquals(RiskState.SAFE, a.state());
        assertEquals(Duration.ofMinutes(5), a.transferTime());
        assertEquals(Duration.ZERO, a.stalenessMargin());
        assertEquals(Duration.ofMinutes(6), a.slack());
    }

    @Test
    @DisplayName("Tight: 4 min late → 2 min slack → AT_RISK")
    void tightConnection() {
        Assessment a = evaluateAt("16:12", leg1("16:31").build(), leg2().build());

        assertEquals(RiskState.AT_RISK, a.state());
        assertEquals(Duration.ofMinutes(2), a.slack());
    }

    @Test
    @DisplayName("Exactly at the threshold (3 min) counts as SAFE")
    void thresholdIsInclusiveForSafe() {
        Assessment a = evaluateAt("16:12", leg1("16:30").build(), leg2().build());

        assertEquals(Duration.ofMinutes(3), a.slack());
        assertEquals(RiskState.SAFE, a.state());
    }

    @Test
    @DisplayName("Don't panic: 4 min to change is under the recommended 5, but above the ~3 min minimum → AT_RISK")
    void underRecommendedButAboveMinimumIsAtRisk() {
        Assessment a = evaluateAt("16:12", leg1("16:34").build(), leg2().build());

        assertEquals(Duration.ofMinutes(4), a.timeToChange());
        assertEquals(Duration.ofMinutes(3), a.minimumTransfer());
        assertEquals(Duration.ofMinutes(-1), a.slack());
        assertEquals(RiskState.AT_RISK, a.state());
    }

    @Test
    @DisplayName("Exactly the minimum (3 min to change) is still AT_RISK, not MISSED")
    void exactlyMinimumIsAtRisk() {
        Assessment a = evaluateAt("16:12", leg1("16:35").build(), leg2().build());

        assertEquals(Duration.ofMinutes(3), a.timeToChange());
        assertEquals(RiskState.AT_RISK, a.state());
    }

    @Test
    @DisplayName("Not reachable: only 2 min to change, less than the ~3 min minimum, even though U 2002 is still there")
    void unreachableBeforeLeg2Leaves() {
        Assessment a = evaluateAt("16:12", leg1("16:36").build(), leg2().build());

        assertEquals(Duration.ofMinutes(2), a.timeToChange());
        assertEquals(RiskState.UNREACHABLE, a.state());
    }

    @Test
    @DisplayName("Even if leg 2 is expected to leave before we arrive, it is not MISSED until it has left")
    void notMissedUntilLeg2HasLeft() {
        Assessment a = evaluateAt("16:12", leg1("16:40").build(), leg2().build());

        assertTrue(a.timeToChange().isNegative());
        assertEquals(RiskState.UNREACHABLE, a.state());
    }

    @Test
    @DisplayName("Missed: U 2002 has actually left and R 1001 was not there in time")
    void missedOnceLeg2HasLeft() {
        TrainStatus leg1 = train(1001, "R 1001").dep("KE", "16:10").actual("16:10")
                .arr("PSL", "16:27").actual("16:36").track("7").fetchedAt("16:38").build();
        TrainStatus leg2 = train(2002, "U 2002").dep("PSL", "16:38").actual("16:38").track("3")
                .arr("LPV", "16:46").fetchedAt("16:38").build();

        Assessment a = evaluateAt("16:38", leg1, leg2);

        assertTrue(a.leg2Departed());
        assertEquals(RiskState.MISSED, a.state());
    }

    @Test
    @DisplayName("Leg 2 has left, but leg 1 arrived with enough time: assume the passenger made it")
    void madeItWhenLeg2Leaves() {
        TrainStatus leg1 = train(1001, "R 1001").dep("KE", "16:10").actual("16:10")
                .arr("PSL", "16:27").actual("16:34").track("7").fetchedAt("16:38").build();
        TrainStatus leg2 = train(2002, "U 2002").dep("PSL", "16:38").actual("16:38").track("3")
                .arr("LPV", "16:46").fetchedAt("16:38").build();

        assertEquals(RiskState.SAFE, evaluateAt("16:38", leg1, leg2).state()); // 4 min ≥ 3 min minimum
    }

    @Test
    @DisplayName("Passenger's extra time (slow pace / luggage) raises both the minimum and the plan")
    void personalExtraTime() {
        // 4 min to change: AT_RISK normally (minimum 3)...
        assertEquals(RiskState.AT_RISK, evaluateAt("16:12", leg1("16:34").build(), leg2().build()).state());

        // ...but with +2 min of their own, the minimum becomes 5 and the plan 7 → UNREACHABLE.
        Assessment a = evaluator.evaluate(JOURNEY.withExtraChangeTime(Duration.ofMinutes(2)),
                leg1("16:34").build(), leg2().build(), at("16:12"));

        assertEquals(Duration.ofMinutes(5), a.minimumTransfer());
        assertEquals(Duration.ofMinutes(7), a.transferTime());
        assertEquals(Duration.ofMinutes(2), a.platformAllowance());
        assertEquals(RiskState.UNREACHABLE, a.state());
    }

    @Test
    @DisplayName("The minimum is per station: 4 min to change at Helsinki (minimum 5) is UNREACHABLE")
    void minimumDependsOnStation() {
        Journey viaHelsinki = new Journey("hki", "KE", 1001, Trains.DAY, "HKI", 2002, Trains.DAY, "LPV");
        TrainStatus leg1 = train(1001, "R 1001").dep("KE", "16:10").actual("16:10")
                .arr("HKI", "16:32").est("16:34").track("9").fetchedAt("16:12").build();
        TrainStatus leg2 = train(2002, "U 2002").dep("HKI", "16:38").est("16:38").track("9")
                .arr("LPV", "16:50").fetchedAt("16:12").build();

        Assessment a = evaluator.evaluate(viaHelsinki, leg1, leg2, at("16:12"));

        assertEquals(Duration.ofMinutes(5), a.minimumTransfer());
        assertEquals(RiskState.UNREACHABLE, a.state());
    }

    @Test
    @DisplayName("Stale: the same estimate, but no report for 8 min → +3 min margin turns SAFE into AT_RISK")
    void staleDataWidensMargin() {
        // Fresh, 16:28 would give 10 - 5 = 5 min slack: SAFE.
        assertEquals(RiskState.SAFE, evaluateAt("16:12", leg1("16:28").build(), leg2().build()).state());

        // Snapshot fetched just now, but the train last reported at 16:10: 8 min of silence.
        Assessment stale = evaluateAt("16:18", leg1("16:28").fetchedAt("16:18").build(), leg2().fetchedAt("16:18").build());

        assertEquals(Duration.ofMinutes(8), stale.leg1DataAge());
        assertEquals(Duration.ofMinutes(3), stale.stalenessMargin()); // ceil((8 - 2) / 2) = 3
        assertEquals(Duration.ofMinutes(2), stale.slack());
        assertEquals(RiskState.AT_RISK, stale.state());
    }

    @Test
    @DisplayName("Stale: an old snapshot (failed polls) is stale even if the train reported recently")
    void oldSnapshotIsStale() {
        Assessment a = evaluateAt("16:20", leg1("16:28").fetchedAt("16:11").build(), leg2().build());

        assertEquals(Duration.ofMinutes(10), a.leg1DataAge());
        assertEquals(Duration.ofMinutes(4), a.stalenessMargin());
        assertEquals(RiskState.AT_RISK, a.state());
    }

    @Test
    @DisplayName("Stale: old data alone never produces MISSED, only AT_RISK")
    void staleDataNeverCausesMissedOnItsOwn() {
        // Best estimate says 2 min slack (AT_RISK); 20 min of silence → max margin 5 min → slack -3.
        Assessment a = evaluateAt("16:30", leg1("16:31").fetchedAt("16:30").build(), leg2().fetchedAt("16:30").build());

        assertEquals(Duration.ofMinutes(5), a.stalenessMargin());
        assertTrue(a.slack().isNegative());
        assertEquals(RiskState.AT_RISK, a.state());
        assertTrue(a.notes().stream().anyMatch(n -> n.contains("has not reported for 20 min")));
    }

    @Test
    @DisplayName("No live estimate: use the timetable but never assume on time (min 3 min margin)")
    void scheduleOnlyFallsBackWithMargin() {
        TrainStatus leg1 = train(1001, "R 1001")
                .dep("KE", "16:10").actual("16:10")
                .arr("PSL", "16:28").track("7") // no estimate at all
                .fetchedAt("16:12").build();

        Assessment a = evaluateAt("16:12", leg1, leg2().build());

        assertEquals(EstimateQuality.SCHEDULE_ONLY, a.leg1EtaQuality());
        assertEquals(at("16:28"), a.leg1Eta());
        assertEquals(Duration.ofMinutes(5), a.slackBeforeMargin()); // would be SAFE if we trusted it
        assertEquals(Duration.ofMinutes(3), a.stalenessMargin());
        assertEquals(RiskState.AT_RISK, a.state());
        assertTrue(a.notes().stream().anyMatch(n -> n.contains("No live estimate")));
    }

    @Test
    @DisplayName("Unknown platform: +4 min instead of +2 min turns SAFE into AT_RISK")
    void unknownPlatformAddsTransferTime() {
        // Known, different platforms: 9 - 5 = 4 min → SAFE.
        assertEquals(RiskState.SAFE, evaluateAt("16:12", leg1("16:29").build(), leg2().build()).state());

        // Leg 2's platform not published yet (blank in the feed): 9 - (3 + 4) = 2 min → AT_RISK.
        TrainStatus leg2 = train(2002, "U 2002")
                .dep("PSL", "16:38").est("16:38").track("  ")
                .arr("LPV", "16:46")
                .fetchedAt("16:12").build();
        Assessment a = evaluateAt("16:12", leg1("16:29").build(), leg2);

        assertEquals(Duration.ofMinutes(7), a.transferTime());
        assertEquals(Duration.ofMinutes(4), a.platformAllowance());
        assertEquals(RiskState.AT_RISK, a.state());
    }

    @Test
    @DisplayName("Same platform: only the base transfer time applies")
    void samePlatformUsesBaseTime() {
        TrainStatus leg2 = train(2002, "U 2002")
                .dep("PSL", "16:38").est("16:38").track("7")
                .arr("LPV", "16:46").fetchedAt("16:12").build();

        Assessment a = evaluateAt("16:12", leg1("16:31").build(), leg2);

        assertEquals(Duration.ofMinutes(3), a.transferTime());
        assertEquals(RiskState.SAFE, a.state()); // 7 - 3 = 4
    }

    @Test
    @DisplayName("Leg 2 running late (fresh data) can save the connection")
    void lateLeg2SavesConnection() {
        TrainStatus leg2 = train(2002, "U 2002")
                .dep("PSL", "16:38").est("16:42").track("3")
                .arr("LPV", "16:46").fetchedAt("16:12").build();

        Assessment a = evaluateAt("16:12", leg1("16:34").build(), leg2);

        assertEquals(at("16:42"), a.leg2Departure());
        assertEquals(RiskState.SAFE, a.state()); // 8 - 5 = 3
    }

    @Test
    @DisplayName("Leg 2 reported late, but the report is stale: assume it leaves on time")
    void staleLeg2DelayIsIgnored() {
        TrainStatus leg2 = train(2002, "U 2002")
                .dep("PSL", "16:38").est("16:42").track("3")
                .arr("LPV", "16:46").fetchedAt("16:05").build();

        Assessment a = evaluateAt("16:12", leg1("16:36").build(), leg2);

        assertEquals(at("16:38"), a.leg2Departure()); // fresh, it would have given 6 min to change
        assertEquals(RiskState.UNREACHABLE, a.state());
        assertTrue(a.notes().stream().anyMatch(n -> n.contains("report is old")));
    }

    @Test
    @DisplayName("A cancelled connecting train means MISSED, whatever the slack")
    void cancelledLeg2IsMissed() {
        Assessment a = evaluateAt("16:12", leg1("16:27").build(), leg2().cancelled().build());

        assertEquals(RiskState.MISSED, a.state());
        assertTrue(a.notes().stream().anyMatch(n -> n.contains("U 2002 is cancelled")));
    }

    @Test
    @DisplayName("After leg 1 has arrived, its time is a fact: no staleness margin")
    void actualArrivalHasNoMargin() {
        TrainStatus leg1 = train(1001, "R 1001")
                .dep("KE", "16:10").actual("16:10")
                .arr("PSL", "16:27").actual("16:30").track("7")
                .fetchedAt("16:20").build(); // old snapshot does not matter for an actual time

        Assessment a = evaluateAt("16:33", leg1, leg2().build());

        assertEquals(EstimateQuality.ACTUAL, a.leg1EtaQuality());
        assertEquals(Duration.ZERO, a.stalenessMargin());
        assertEquals(Duration.ofMinutes(3), a.slack());
    }

    @Test
    @DisplayName("Crossing midnight in Helsinki: 23:55 arrival, 00:06 next-day departure → 6 min slack")
    void journeyAcrossHelsinkiMidnight() {
        LocalDate dec17 = LocalDate.of(2026, 12, 17);
        LocalDate dec18 = LocalDate.of(2026, 12, 18); // Digitraffic: leg 2 belongs to the next local day
        Journey night = new Journey("night", "KE", 1001, dec17, "PSL", 2002, dec18, "LPV");

        TrainStatus leg1 = train(1001, "R 1001")
                .dep("KE", at(dec17, "21:38")).actual("21:38")
                .arr("PSL", at(dec17, "21:55")).est(at(dec17, "21:55")).track("7")  // 23:55 Helsinki
                .fetchedAt(at(dec17, "21:39")).build();
        TrainStatus leg2 = train(2002, "U 2002").departureDate(dec18)
                .dep("PSL", at(dec17, "22:06")).est(at(dec17, "22:06")).track("3")  // 00:06 Helsinki, Dec 18
                .arr("LPV", at(dec17, "22:14"))
                .fetchedAt(at(dec17, "21:39")).build();

        Assessment a = evaluator.evaluate(night, leg1, leg2, at(dec17, "21:40"));

        assertEquals(Duration.ofMinutes(6), a.slack());
        assertEquals(RiskState.SAFE, a.state());
    }

    @Test
    @DisplayName("Chosen change time replaces the station minimum: 10 min chosen, 9 min to change → UNREACHABLE")
    void chosenChangeTime() {
        Journey tenMinutes = JOURNEY.withChangeTime(Duration.ofMinutes(10));
        // 16:29 arrival, 16:38 departure: 9 min, fine at the station's 3 min minimum...
        assertEquals(RiskState.SAFE, evaluateAt("16:12", leg1("16:27").build(), leg2().build()).state());
        Assessment a = evaluator.evaluate(tenMinutes, leg1("16:29").build(), leg2().build(), at("16:12"));

        assertEquals(Duration.ofMinutes(10), a.minimumTransfer());
        assertEquals(Duration.ofMinutes(12), a.transferTime(), "10 chosen + 2 for the platform change");
        assertEquals(Duration.ZERO, a.personalExtra(), "the chosen time already includes everything personal");
        assertEquals(RiskState.UNREACHABLE, a.state());
        assertTrue(a.chance() < 0.5, "not reachable is always under 50%: " + a.chance());
    }

    @Test
    @DisplayName("Weather adds to the plan (SAFE → AT_RISK) but never to the minimum")
    void weatherOnlyRaisesThePlan() {
        WeatherCaution snow = new WeatherCaution(Duration.ofMinutes(2), "-14°C, heavy snow", "heavy snow");
        // 9 min to change, plan 5: slack 4 → SAFE. With +2 for snow: slack 2 → AT_RISK.
        assertEquals(RiskState.SAFE, evaluateAt("16:12", leg1("16:29").build(), leg2().build()).state());
        Assessment a = evaluator.evaluate(JOURNEY, leg1("16:29").build(), leg2().build(), at("16:12"), snow);
        assertEquals(RiskState.AT_RISK, a.state());
        assertEquals(Duration.ofMinutes(7), a.transferTime());
        assertEquals(Duration.ofMinutes(3), a.minimumTransfer(), "the minimum is unchanged");
        assertTrue(a.notes().stream().anyMatch(n -> n.contains("heavy snow")), a.notes().toString());

        // 2 min to change is not reachable with or without snow; snow alone never makes it so.
        Assessment b = evaluator.evaluate(JOURNEY, leg1("16:34").build(), leg2().build(), at("16:12"), snow);
        assertEquals(RiskState.AT_RISK, b.state(), "4 min ≥ 3 min minimum, so still reachable in snow");
    }

    @Test
    @DisplayName("Chance follows the state: comfortable is high, at the minimum about 50%, too short is low")
    void chanceFollowsState() {
        double comfortable = evaluateAt("16:12", leg1("16:27").build(), leg2().build()).chance();
        double atMinimum = evaluateAt("16:12", leg1("16:35").build(), leg2().build()).chance();
        double tooShort = evaluateAt("16:12", leg1("16:37").build(), leg2().build()).chance();

        assertEquals(0.95, comfortable, 1e-9, "capped at 95% until decided");
        assertEquals(0.5, atMinimum, 0.01);
        assertTrue(tooShort < 0.5 && tooShort >= 0.05, "tooShort " + tooShort);
    }
}
