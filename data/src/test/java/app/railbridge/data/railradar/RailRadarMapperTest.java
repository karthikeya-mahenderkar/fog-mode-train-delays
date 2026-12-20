package app.railbridge.data.railradar;

import com.fasterxml.jackson.databind.JsonNode;
import app.railbridge.data.Json;
import app.railbridge.engine.model.EstimateQuality;
import app.railbridge.engine.model.Segment;
import app.railbridge.engine.model.TrainStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Real responses recorded on 2026-12-20 around 18:44 IST. */
class RailRadarMapperTest {

    private static final Instant FETCHED = Instant.parse("2026-12-20T13:14:31Z"); // 18:44:31 IST

    private static JsonNode data(String file) throws Exception {
        try (InputStream in = RailRadarMapperTest.class.getResourceAsStream("/railradar/" + file)) {
            return Json.mapper().readTree(in).path("data");
        }
    }

    private static Instant ist(String localDateTime) {
        return java.time.LocalDateTime.parse(localDateTime).atZone(RailRadarMapper.IST).toInstant();
    }

    @Test
    @DisplayName("12723 Telangana Exp: passed halts are actual times, halts ahead are RailRadar's forecast")
    void liveTrain() throws Exception {
        TrainStatus t = RailRadarMapper.live(data("live-12723.json"), 12723, LocalDate.of(2026, 12, 20), FETCHED);

        assertEquals("12723 Telangana Express", t.label());
        assertEquals(LocalDate.of(2026, 12, 20), t.departureDate());
        assertFalse(t.cancelled());

        // Nagpur (passed): observed 16:00:42 arrival, 41 min late.
        Segment hybToNgp = t.segment("HYB", "NGP").orElseThrow();
        assertEquals(EstimateQuality.ACTUAL, hybToNgp.arrival().quality());
        assertEquals(Instant.parse("2026-12-20T10:30:42Z"), hybToNgp.arrival().actual());

        // Bhopal (ahead): timetable 21:45, forecast 22:28, platform 2.
        Segment ngpToBpl = t.segment("NGP", "BPL").orElseThrow();
        assertEquals(EstimateQuality.LIVE_ESTIMATE, ngpToBpl.arrival().quality());
        assertEquals(ist("2026-12-20T21:45"), ngpToBpl.arrival().scheduled());
        assertEquals(ist("2026-12-20T22:28"), ngpToBpl.arrival().liveEstimate());
        assertEquals("2", ngpToBpl.arrival().track());

        // A non-halt (Barsali, where it is right now) is not a stop you can board at.
        assertTrue(t.segment("NGP", "BYS").isEmpty());
    }

    @Test
    @DisplayName("Data age uses the last GPS report (18:44:08), not the last station passed (Nagpur 16:16)")
    void dataAgeFromGps() throws Exception {
        TrainStatus t = RailRadarMapper.live(data("live-12723.json"), 12723, LocalDate.of(2026, 12, 20), FETCHED);
        assertEquals(ist("2026-12-20T18:44:08"), t.lastReportedAt().orElseThrow());
        assertTrue(t.dataAge(FETCHED).compareTo(Duration.ofMinutes(1)) < 0, "fresh: " + t.dataAge(FETCHED));
    }

    @Test
    @DisplayName("Trains between: day numbers and start dates give real times (Konark starts the day before)")
    void between() throws Exception {
        List<TrainStatus> all = new ArrayList<>();
        for (JsonNode row : data("between-SC-BZA.json").path("trains")) {
            RailRadarMapper.between(row, LocalDate.of(2026, 12, 20), FETCHED).ifPresent(all::add);
        }
        assertEquals(22, all.size());

        TrainStatus konark = all.stream().filter(t -> t.number() == 11019).findFirst().orElseThrow();
        assertEquals(LocalDate.of(2026, 12, 19), konark.departureDate(), "started on the 19th, at SC on day 2");
        Segment ride = konark.segment("SC", "BZA").orElseThrow();
        assertEquals(ist("2026-12-20T03:40"), ride.departure().scheduled());
        assertEquals(ist("2026-12-20T04:32:07"), ride.departure().actual(), "it has left SC");
        assertEquals(ist("2026-12-20T09:20").plus(Duration.ofMinutes(52)), ride.arrival().liveEstimate());
    }
}
