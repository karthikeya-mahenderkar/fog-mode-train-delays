package app.railbridge.engine;

import app.railbridge.engine.time.TimeDisplay;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TimeDisplayTest {

    @Test
    @DisplayName("Winter: Helsinki UTC+2, IST UTC+5:30")
    void winterTime() {
        assertEquals("18:42 Helsinki / 22:12 IST", TimeDisplay.time(Instant.parse("2026-12-17T16:42:00Z")));
    }

    @Test
    @DisplayName("Summer: Helsinki moves to UTC+3, IST does not change")
    void summerTime() {
        assertEquals("18:42 Helsinki / 21:12 IST", TimeDisplay.time(Instant.parse("2026-07-01T15:42:00Z")));
    }

    @Test
    @DisplayName("Crossing midnight in IST only: 20:20 → 20:40 Helsinki is 23:50 → 00:10 IST")
    void crossesMidnightInIst() {
        Instant checkedAt = Instant.parse("2026-12-17T18:20:00Z");
        Instant departure = Instant.parse("2026-12-17T18:40:00Z");

        assertEquals("20:20 Helsinki / 23:50 IST", TimeDisplay.time(checkedAt, checkedAt));
        assertEquals("20:40 Helsinki / 00:10 IST (+1d)", TimeDisplay.time(departure, checkedAt));
    }

    @Test
    @DisplayName("Crossing midnight in Helsinki only: 23:50 → 00:06 Helsinki is 03:20 → 03:36 IST")
    void crossesMidnightInHelsinki() {
        Instant checkedAt = Instant.parse("2026-12-17T21:50:00Z");
        Instant departure = Instant.parse("2026-12-17T22:06:00Z");

        assertEquals("00:06 Helsinki (+1d) / 03:36 IST", TimeDisplay.time(departure, checkedAt));
    }

    @Test
    @DisplayName("Full date shows the two zones on different days")
    void dateTimeAcrossDays() {
        assertEquals("Thu 17 Dec 23:50 Helsinki / Fri 18 Dec 03:20 IST",
                TimeDisplay.dateTime(Instant.parse("2026-12-17T21:50:00Z")));
    }
}
