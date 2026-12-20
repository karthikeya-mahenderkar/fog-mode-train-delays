package app.railbridge.data;

import com.fasterxml.jackson.core.type.TypeReference;
import app.railbridge.data.digitraffic.TrainDto;
import app.railbridge.data.digitraffic.TrainMapper;
import app.railbridge.engine.model.Segment;
import app.railbridge.engine.model.StopTime;
import app.railbridge.engine.model.TrainStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Parses a real Digitraffic response (ring-line commuter train P 8652, recorded 17 Dec 2026). */
class TrainMapperTest {

    private static TrainStatus load() throws Exception {
        try (InputStream in = TrainMapperTest.class.getResourceAsStream("/train-8652-sample.json")) {
            List<TrainDto> dtos = Json.mapper().readValue(in, new TypeReference<List<TrainDto>>() { });
            return TrainMapper.toStatus(dtos.getFirst(), Instant.parse("2026-12-17T08:50:00Z"));
        }
    }

    @Test
    @DisplayName("Maps a real response: label, rows, UTC times")
    void mapsRealResponse() throws Exception {
        TrainStatus t = load();

        assertEquals(8652, t.number());
        assertEquals("P 8652", t.label());
        assertEquals(66, t.stops().size());
        StopTime first = t.stops().getFirst();
        assertEquals("HKI", first.station());
        assertEquals(Instant.parse("2026-12-17T08:38:00Z"), first.scheduled());
        assertEquals("18", first.track());
    }

    @Test
    @DisplayName("Pass-through rows are not passenger stops, and blank tracks become null")
    void passThroughRowsAndBlankTracks() throws Exception {
        StopTime kivihaka = load().stops().stream()
                .filter(s -> s.station().equals("KHK")).findFirst().orElseThrow();

        assertFalse(kivihaka.passengerStop());
        assertNull(kivihaka.track());
    }

    @Test
    @DisplayName("Ring line: Pasila → Helsinki finds the arrival at the end of the loop")
    void ringLineSegment() throws Exception {
        Segment s = load().segment("PSL", "HKI").orElseThrow();

        assertTrue(s.arrival().scheduled().isAfter(s.departure().scheduled()));
        assertEquals(StopTime.Type.ARRIVAL, s.arrival().type());
    }
}
