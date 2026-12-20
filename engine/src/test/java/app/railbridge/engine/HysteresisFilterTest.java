package app.railbridge.engine;

import app.railbridge.engine.model.EstimateQuality;
import app.railbridge.engine.model.RiskState;
import app.railbridge.engine.policy.RiskThresholds;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static app.railbridge.engine.model.RiskState.AT_RISK;
import static app.railbridge.engine.model.RiskState.MISSED;
import static app.railbridge.engine.model.RiskState.SAFE;
import static org.junit.jupiter.api.Assertions.assertEquals;

class HysteresisFilterTest {

    private final HysteresisFilter filter = new HysteresisFilter(RiskThresholds.defaults());

    /** A raw assessment with a given state and slack; other fields do not matter here. */
    private static Assessment raw(RiskState state, int slackMinutes) {
        Duration slack = Duration.ofMinutes(slackMinutes);
        return new Assessment(state, slack, slack, slack.plusMinutes(5), Instant.EPOCH, EstimateQuality.LIVE_ESTIMATE,
                "1", Instant.EPOCH, "2", false, Duration.ofMinutes(5), Duration.ofMinutes(3), Duration.ZERO, Duration.ZERO, Duration.ZERO,
                List.of(), app.railbridge.engine.model.WeatherCaution.NONE, 0.5);
    }

    private TrackerState run(TrackerState start, Assessment... checks) {
        TrackerState s = start;
        for (Assessment a : checks) {
            s = filter.next(s, a);
        }
        return s;
    }

    @Test
    @DisplayName("First check adopts the raw state as-is")
    void firstCheckAdoptsRawState() {
        assertEquals(AT_RISK, filter.next(TrackerState.initial(), raw(AT_RISK, 2)).confirmed());
    }

    @Test
    @DisplayName("Worse news is confirmed immediately")
    void degradesImmediately() {
        assertEquals(AT_RISK, filter.next(TrackerState.confirmed(SAFE), raw(AT_RISK, 2)).confirmed());
        assertEquals(MISSED, filter.next(TrackerState.confirmed(AT_RISK), raw(MISSED, -1)).confirmed());
        assertEquals(MISSED, filter.next(TrackerState.confirmed(SAFE), raw(MISSED, -4)).confirmed());
    }

    @Test
    @DisplayName("Recovery to SAFE needs slack ≥ 5 min on 2 consecutive checks")
    void recoveryNeedsTwoGoodChecks() {
        TrackerState afterOne = run(TrackerState.confirmed(AT_RISK), raw(SAFE, 6));
        assertEquals(AT_RISK, afterOne.confirmed());
        assertEquals(SAFE, afterOne.pending());

        TrackerState afterTwo = filter.next(afterOne, raw(SAFE, 6));
        assertEquals(SAFE, afterTwo.confirmed());
    }

    @Test
    @DisplayName("Slack of 4 min is 'SAFE' to the evaluator, but not enough to recover to SAFE")
    void hysteresisBandBlocksRecovery() {
        TrackerState s = run(TrackerState.confirmed(AT_RISK),
                raw(SAFE, 4), raw(SAFE, 4), raw(SAFE, 4), raw(SAFE, 4));
        assertEquals(AT_RISK, s.confirmed());
    }

    @Test
    @DisplayName("Jitter around the threshold causes one change, not a flip-flop")
    void jitterDoesNotFlipFlop() {
        TrackerState s = TrackerState.confirmed(SAFE);
        int changes = 0;
        int[] slackSeries = {4, 2, 4, 2, 3, 2, 4};
        for (int slack : slackSeries) {
            RiskState rawState = slack >= 3 ? SAFE : AT_RISK;
            TrackerState next = filter.next(s, raw(rawState, slack));
            if (next.confirmed() != s.confirmed()) changes++;
            s = next;
        }
        assertEquals(1, changes);
        assertEquals(AT_RISK, s.confirmed());
    }

    @Test
    @DisplayName("An interrupted improvement starts counting again")
    void interruptedImprovementResets() {
        TrackerState s = run(TrackerState.confirmed(AT_RISK), raw(SAFE, 6), raw(AT_RISK, 2), raw(SAFE, 6));
        assertEquals(AT_RISK, s.confirmed());
        assertEquals(1, s.pendingCount());
    }

    @Test
    @DisplayName("MISSED only reverts when the connection is really possible again on 2 checks")
    void missedRecoversCautiously() {
        TrackerState one = run(TrackerState.confirmed(MISSED), raw(AT_RISK, 1));
        assertEquals(MISSED, one.confirmed());

        TrackerState flapped = filter.next(one, raw(MISSED, -1));
        assertEquals(MISSED, flapped.confirmed());
        assertEquals(null, flapped.pending());

        // SAFE with only 4 min slack is treated as an AT_RISK target, still needing 2 checks.
        TrackerState recovered = run(flapped, raw(SAFE, 4), raw(SAFE, 4));
        assertEquals(AT_RISK, recovered.confirmed());
    }
}
