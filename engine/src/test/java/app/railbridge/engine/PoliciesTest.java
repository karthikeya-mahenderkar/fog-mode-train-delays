package app.railbridge.engine;

import app.railbridge.engine.model.EstimateQuality;
import app.railbridge.engine.policy.StalenessPolicy;
import app.railbridge.engine.policy.TransferTimePolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PoliciesTest {

    private final StalenessPolicy staleness = StalenessPolicy.defaults();
    private final TransferTimePolicy transfer = TransferTimePolicy.defaults();

    @ParameterizedTest(name = "live estimate {0}s old → {1} min margin")
    @CsvSource({"0,0", "120,0", "121,1", "240,1", "241,2", "420,3", "1800,5"})
    void liveEstimateMarginSteps(long ageSeconds, long expectedMinutes) {
        assertEquals(Duration.ofMinutes(expectedMinutes),
                staleness.marginFor(EstimateQuality.LIVE_ESTIMATE, Duration.ofSeconds(ageSeconds)));
    }

    @Test
    @DisplayName("Timetable-only gets at least 3 min, even when 'fresh'")
    void scheduleOnlyHasFloor() {
        assertEquals(Duration.ofMinutes(3), staleness.marginFor(EstimateQuality.SCHEDULE_ONLY, Duration.ZERO));
        assertEquals(Duration.ofMinutes(5), staleness.marginFor(EstimateQuality.SCHEDULE_ONLY, Duration.ofMinutes(20)));
    }

    @Test
    @DisplayName("Actual times never get a margin")
    void actualHasNoMargin() {
        assertEquals(Duration.ZERO, staleness.marginFor(EstimateQuality.ACTUAL, Duration.ofHours(1)));
    }

    @Test
    @DisplayName("A measured platform pair overrides the generic penalty, only for that exact pair")
    void measuredPlatformPair() {
        TransferTimePolicy measured = transfer.withMeasuredPair("PSL", "7", "3", Duration.ofMinutes(4));

        assertEquals(Duration.ofMinutes(4), measured.transferTime("PSL", "7", "3"));  // measured
        assertEquals(Duration.ofMinutes(5), measured.transferTime("PSL", "3", "7"));  // reverse not measured
        assertEquals(Duration.ofMinutes(5), measured.transferTime("PSL", "7", "8"));  // generic +2
        assertEquals(Duration.ofMinutes(7), measured.transferTime("PSL", "7", null)); // unknown still +4
        assertEquals(Duration.ofMinutes(3), measured.minimumTime("PSL"));             // minimum unchanged
    }

    @Test
    @DisplayName("A measured pair can never go below the station minimum")
    void measuredPairIsClampedToMinimum() {
        TransferTimePolicy measured = transfer.withMeasuredPair("PSL", "7", "8", Duration.ofMinutes(1));
        assertEquals(Duration.ofMinutes(3), measured.transferTime("PSL", "7", "8"));
    }

    @ParameterizedTest(name = "{0}: track {1} → {2}: {3} min")
    @CsvSource(nullValues = "null", value = {
            "PSL, 7, 7, 3",
            "PSL, 7, 3, 5",
            "PSL, null, 3, 7",
            "PSL, 7, null, 7",
            "HKI, 4, 4, 5",
            "HKI, 4, 9, 7",
    })
    void transferTimes(String station, String arrTrack, String depTrack, long expectedMinutes) {
        assertEquals(Duration.ofMinutes(expectedMinutes), transfer.transferTime(station, arrTrack, depTrack));
    }
}
