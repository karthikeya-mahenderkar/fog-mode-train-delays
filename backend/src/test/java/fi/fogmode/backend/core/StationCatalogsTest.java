package fi.fogmode.backend.core;

import fi.fogmode.data.digitraffic.StationDto;
import fi.fogmode.engine.time.SettableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StationCatalogsTest {

    @Test
    @DisplayName("Only Finnish passenger stations, sorted by name, without the word 'asema'")
    void passengerStations() {
        List<Station> s = StationCatalogs.passengerStations(List.of(
                new StationDto("PSL", "Pasila asema", true, "FI", "STATION"),
                new StationDto("HKI", "Helsinki asema", true, "FI", "STATION"),
                new StationDto("ILR", "Ilmala ratapiha", false, "FI", "STATION"),
                new StationDto("MVA", "Moskva Leningradski", true, "RU", "STATION")));
        assertEquals(List.of(new Station("HKI", "Helsinki"), new Station("PSL", "Pasila")), s);
    }

    @Test
    @DisplayName("Loaded once a day; a failed reload keeps the old list")
    void cached() {
        SettableClock clock = new SettableClock(Instant.parse("2026-12-17T10:00:00Z"));
        AtomicInteger loads = new AtomicInteger();
        StationCatalog c = StationCatalogs.cached(() -> {
            if (loads.incrementAndGet() > 1) throw new RuntimeException("Digitraffic down");
            return List.of(new Station("PSL", "Pasila"));
        }, clock);
        c.stations();
        c.stations();
        assertEquals(1, loads.get());
        clock.advance(Duration.ofDays(2));
        assertEquals(List.of(new Station("PSL", "Pasila")), c.stations());
        assertEquals(2, loads.get());
    }
}
