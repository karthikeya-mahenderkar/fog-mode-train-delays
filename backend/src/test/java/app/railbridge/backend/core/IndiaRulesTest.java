package app.railbridge.backend.core;

import app.railbridge.engine.TrainDataSource;
import app.railbridge.engine.model.Journey;
import app.railbridge.engine.model.StopTime;
import app.railbridge.engine.model.TrainStatus;
import app.railbridge.engine.time.SettableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The rules that keep India within RailRadar's 500 calls a month, and the chosen change time. */
class IndiaRulesTest {

    private static final Instant ETA = Instant.parse("2026-12-20T16:58:00Z"); // 22:28 IST at Bhopal

    @Test
    @DisplayName("Cadence: Finland every minute; India hourly while 2 h+ away, then every 15 min, last 45 min every 5")
    void cadence() {
        Instant last = ETA.minus(Duration.ofMinutes(100));
        assertTrue(CheckCadence.due(Country.FI, ETA.minusSeconds(60), ETA, ETA));
        assertTrue(CheckCadence.due(Country.IN, null, ETA, ETA.minus(Duration.ofHours(5))), "first check always");
        assertFalse(CheckCadence.due(Country.IN, ETA.minus(Duration.ofHours(4)), ETA, ETA.minus(Duration.ofMinutes(210))));
        assertTrue(CheckCadence.due(Country.IN, ETA.minus(Duration.ofHours(4)), ETA, ETA.minus(Duration.ofHours(3))),
                "more than 2 h away (a late train): hourly");
        assertFalse(CheckCadence.due(Country.IN, last, ETA, last.plus(Duration.ofMinutes(10))));
        assertTrue(CheckCadence.due(Country.IN, last, ETA, last.plus(Duration.ofMinutes(15))));
        Instant near = ETA.minus(Duration.ofMinutes(30));
        assertFalse(CheckCadence.due(Country.IN, near, ETA, near.plus(Duration.ofMinutes(3))));
        assertTrue(CheckCadence.due(Country.IN, near, ETA, near.plus(Duration.ofMinutes(5))));
        assertTrue(CheckCadence.due(Country.IN, ETA, ETA, ETA.plus(Duration.ofMinutes(5))), "after arrival, until B leaves");
    }

    private static Journey journey() {
        return new Journey("j", "SC", 12723, LocalDate.of(2026, 12, 20), "BPL", 12001, LocalDate.of(2026, 12, 20), "NDLS");
    }

    private static RegistrationRequest req(Integer changeMinutes) {
        return new RegistrationRequest("SC", 12723, "BPL", 12001, "NDLS", null, null, null, "IN", changeMinutes, null);
    }

    @Test
    @DisplayName("Change time: the passenger's 3–15 min wins; else India suggests 10 + traveller extra; Finland keeps the station minimum")
    void changeTime() {
        assertEquals(Duration.ofMinutes(7),
                JourneyService.changeTime(journey(), req(7), Country.IN, TravellerType.LIGHT).changeTime());
        assertEquals(Duration.ofMinutes(13),
                JourneyService.changeTime(journey(), req(null), Country.IN, TravellerType.SENIOR_OR_CHILD).changeTime());
        assertEquals(Duration.ofMinutes(15),
                JourneyService.changeTime(journey(), req(null), Country.IN, TravellerType.WHEELCHAIR).changeTime(),
                "10 + 6 is capped at 15");
        Journey fi = JourneyService.changeTime(journey(), req(null), Country.FI, TravellerType.LUGGAGE);
        assertNull(fi.changeTime());
        assertEquals(Duration.ofMinutes(2), fi.extraChangeTime());
        assertThrows(InvalidRequestException.class,
                () -> JourneyService.changeTime(journey(), req(2), Country.IN, TravellerType.LIGHT));
        assertThrows(InvalidRequestException.class,
                () -> JourneyService.changeTime(journey(), req(16), Country.IN, TravellerType.LIGHT));
    }

    @Test
    @DisplayName("Cache: the same train within 4 min is one call; searches share a quarter-hour slot")
    void cache() {
        AtomicInteger calls = new AtomicInteger();
        SettableClock clock = new SettableClock(ETA);
        TrainDataSource counting = new TrainDataSource() {
            @Override
            public Optional<TrainStatus> train(int number, LocalDate date) {
                calls.incrementAndGet();
                return Optional.of(new TrainStatus(number, date, "T", false,
                        List.of(new StopTime("A", StopTime.Type.DEPARTURE, ETA, null, null, null, true, false)), clock.instant()));
            }

            @Override
            public List<TrainStatus> trainsBetween(String from, String to, Instant after, int limit) {
                calls.incrementAndGet();
                return List.of();
            }
        };
        CachingTrainDataSource cache = new CachingTrainDataSource(counting, clock, Duration.ofMinutes(4), Duration.ofMinutes(10));
        LocalDate d = LocalDate.of(2026, 12, 20);

        cache.train(12723, d);
        clock.set(ETA.plus(Duration.ofMinutes(3)));
        cache.train(12723, d);
        assertEquals(1, calls.get());
        clock.set(ETA.plus(Duration.ofMinutes(5)));
        cache.train(12723, d);
        assertEquals(2, calls.get(), "older than 4 min: fetched again");

        cache.trainsBetween("BPL", "NDLS", Instant.parse("2026-12-20T17:01:00Z"), 10);
        cache.trainsBetween("BPL", "NDLS", Instant.parse("2026-12-20T17:14:00Z"), 10);
        assertEquals(3, calls.get(), "17:01 and 17:14 share the 17:00 slot");
    }

    @Test
    @DisplayName("Weather lookup by place name drops station suffixes")
    void placeName() {
        assertEquals("Vijayawada", OpenMeteoWeather.placeName("Vijayawada Jn"));
        assertEquals("Agra", OpenMeteoWeather.placeName("Agra Cantt"));
        assertEquals("Bhopal", OpenMeteoWeather.placeName("Bhopal Junction"));
        assertEquals("Pasila", OpenMeteoWeather.placeName("Pasila"));
    }
}
