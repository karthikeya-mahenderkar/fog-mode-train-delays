package app.railbridge.engine;

import app.railbridge.engine.model.EstimateQuality;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConnectionChanceTest {

    @Test
    @DisplayName("Φ matches known values")
    void normalCdf() {
        assertEquals(0.5, ConnectionChance.normalCdf(0), 1e-7);
        assertEquals(0.8413, ConnectionChance.normalCdf(1), 1e-4);
        assertEquals(0.1587, ConnectionChance.normalCdf(-1), 1e-4);
        assertEquals(0.9772, ConnectionChance.normalCdf(2), 1e-4);
    }

    @Test
    @DisplayName("Older data means less certainty: the same 2 min margin gives a lower chance")
    void olderDataLessCertain() {
        Duration margin = Duration.ofMinutes(5), minimum = Duration.ofMinutes(3);
        double fresh = ConnectionChance.estimate(margin, minimum, EstimateQuality.LIVE_ESTIMATE, Duration.ZERO);
        double old = ConnectionChance.estimate(margin, minimum, EstimateQuality.LIVE_ESTIMATE, Duration.ofMinutes(10));
        double timetable = ConnectionChance.estimate(margin, minimum, EstimateQuality.SCHEDULE_ONLY, Duration.ofMinutes(10));
        assertTrue(fresh > old && old > timetable, fresh + " > " + old + " > " + timetable);
        assertEquals(0.5, ConnectionChance.sigmaMinutes(EstimateQuality.ACTUAL, Duration.ofHours(1)), 1e-9);
    }

    @Test
    @DisplayName("Shown between 5% and 95% while undecided")
    void capped() {
        assertEquals(0.95, ConnectionChance.estimate(Duration.ofMinutes(60), Duration.ofMinutes(3),
                EstimateQuality.ACTUAL, Duration.ZERO), 1e-9);
        assertEquals(0.05, ConnectionChance.estimate(Duration.ofMinutes(-60), Duration.ofMinutes(3),
                EstimateQuality.ACTUAL, Duration.ZERO), 1e-9);
    }
}
