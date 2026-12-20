package fi.fogmode.backend.core;

import fi.fogmode.engine.TrainDataSource;
import fi.fogmode.engine.model.StopTime;
import fi.fogmode.engine.model.TrainStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static fi.fogmode.backend.core.Harness.DAY;
import static fi.fogmode.backend.core.Harness.EMAIL;
import static fi.fogmode.backend.core.Harness.at;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JourneyServiceTest {

    private final Harness h = new Harness();

    @Test
    @DisplayName("Registering: subscribes the email, saves an ACTIVE journey, schedules checks for the trip")
    void register() {
        JourneyRecord r = h.journeys.register(new RegistrationRequest(" Passenger@Example.COM ", "ke", 9671,
                "psl", 8573, "lpv", DAY, null, 2));

        assertEquals(EMAIL, r.email());
        assertEquals(List.of(EMAIL), h.notifier.subscribed);
        assertEquals(JourneyStatus.ACTIVE, r.status());
        assertFalse(r.emailConfirmed());
        assertTrue(r.tracker().isInitial());
        assertEquals("PSL", r.journey().transfer());
        assertEquals(Duration.ofMinutes(2), r.journey().extraChangeTime());
        assertEquals(r, h.store.items.get(r.id()));
        // R 9671 leaves at 16:10, so checks would start 15:55; it's already 16:05, so now.
        // U 8573 leaves at 16:38; the safety stop is 3 hours later.
        assertEquals(new Fakes.Schedule(at("16:05"), at("19:38")), h.scheduler.schedules.get(r.id()));
    }

    @Test
    @DisplayName("Checks start 15 minutes before leg 1 leaves when registered early")
    void startsBeforeDeparture() {
        Harness early = new Harness(fixed(h)); // the replay's first frame, whatever the time
        early.clock.set(at("15:30"));
        JourneyRecord r = early.register();
        assertEquals(at("15:55"), r.monitorFrom());
    }

    @Test
    @DisplayName("Input errors are clear, and nothing is saved, subscribed or scheduled")
    void rejectsBadInput() {
        assertError("valid email", new RegistrationRequest("not-an-email", "KE", 9671, "PSL", 8573, "LPV", DAY, null, null));
        assertError("station code", new RegistrationRequest(EMAIL, "Kerava!", 9671, "PSL", 8573, "LPV", DAY, null, null));
        assertError("three different", new RegistrationRequest(EMAIL, "KE", 9671, "PSL", 8573, "PSL", DAY, null, null));
        assertError("train number", new RegistrationRequest(EMAIL, "KE", null, "PSL", 8573, "LPV", DAY, null, null));
        assertError("between 0 and 30", new RegistrationRequest(EMAIL, "KE", 9671, "PSL", 8573, "LPV", DAY, null, 45));
        assertError("between yesterday", new RegistrationRequest(EMAIL, "KE", 9671, "PSL", 8573, "LPV", DAY.plusDays(5), null, null));
        assertError("can't find train 1234", new RegistrationRequest(EMAIL, "KE", 1234, "PSL", 8573, "LPV", DAY, null, null));
        assertError("doesn't stop at LPV and then PSL", new RegistrationRequest(EMAIL, "LPV", 9671, "PSL", 8573, "HPL", DAY, null, null));
        assertTrue(h.store.items.isEmpty());
        assertTrue(h.notifier.subscribed.isEmpty());
        assertTrue(h.scheduler.schedules.isEmpty());
    }

    @Test
    @DisplayName("A connecting train that leaves before the first one arrives is rejected")
    void leg2BeforeLeg1() {
        // E 8577 reaches PSL at 16:47; U 8573 leaves PSL at 16:38.
        assertError("before E 8577 arrives", new RegistrationRequest(EMAIL, "HKI", 8577, "PSL", 8573, "LPV", DAY, null, null));
    }

    @Test
    @DisplayName("A connecting train that has already left is rejected")
    void leg2AlreadyLeft() {
        h.clock.set(at("16:40"));
        assertError("U 8573 has already left PSL", Harness.request());
    }

    @Test
    @DisplayName("Across midnight: leg 2 is found under the next day's date without the passenger saying so")
    void connectionAfterMidnight() {
        LocalDate d1 = LocalDate.of(2026, 12, 17);
        LocalDate d2 = d1.plusDays(1);
        // 23:50 Helsinki = 21:50 UTC. Train 2 runs every day; on the 17th it left PSL long before.
        TrainStatus leg1 = train(1, d1, "KE", "2026-12-17T21:50:00Z", "PSL", "2026-12-17T22:05:00Z");
        TrainStatus leg2SameDay = train(2, d1, "PSL", "2026-12-16T22:15:00Z", "LPV", "2026-12-16T22:25:00Z");
        TrainStatus leg2NextDay = train(2, d2, "PSL", "2026-12-17T22:15:00Z", "LPV", "2026-12-17T22:25:00Z");
        TrainDataSource source = new TrainDataSource() {
            public Optional<TrainStatus> train(int number, LocalDate date) {
                return List.of(leg1, leg2SameDay, leg2NextDay).stream()
                        .filter(t -> t.number() == number && t.departureDate().equals(date)).findFirst();
            }
            public List<TrainStatus> trainsBetween(String from, String to, Instant after, int limit) {
                return List.of();
            }
        };
        Harness night = new Harness(source);
        night.clock.set(Instant.parse("2026-12-17T21:00:00Z"));
        JourneyRecord r = night.journeys.register(new RegistrationRequest(EMAIL, "KE", 1, "PSL", 2, "LPV", d1, null, null));
        assertEquals(d1, r.journey().leg1Date());
        assertEquals(d2, r.journey().leg2Date());
    }

    @Test
    @DisplayName("Looking a journey up notices (and remembers) that the email has been confirmed")
    void findCachesConfirmation() {
        JourneyRecord r = h.register();
        assertFalse(h.journeys.find(r.id()).orElseThrow().emailConfirmed());

        h.notifier.confirmedEmails.add(EMAIL);
        assertTrue(h.journeys.find(r.id()).orElseThrow().emailConfirmed());
        assertTrue(h.store.items.get(r.id()).emailConfirmed());

        int checks = h.notifier.confirmationChecks;
        h.journeys.find(r.id());
        assertEquals(checks, h.notifier.confirmationChecks, "once confirmed, SNS is not asked again");
        assertTrue(h.journeys.find("nope").isEmpty());
    }

    @Test
    @DisplayName("Stopping removes the schedule and marks the journey STOPPED")
    void stop() {
        JourneyRecord r = h.register();
        assertEquals(JourneyStatus.STOPPED, h.journeys.stop(r.id()).orElseThrow().status());
        assertTrue(h.scheduler.schedules.isEmpty());
        assertTrue(h.journeys.stop("nope").isEmpty());
    }

    private void assertError(String expected, RegistrationRequest req) {
        InvalidRequestException e = assertThrows(InvalidRequestException.class, () -> h.journeys.register(req));
        assertTrue(e.getMessage().contains(expected), () -> "message: " + e.getMessage());
    }

    /** The replay's 16:05 frame, served at any time (so we can pretend it's 15:30). */
    private static TrainDataSource fixed(Harness h) {
        return new TrainDataSource() {
            public Optional<TrainStatus> train(int number, LocalDate date) {
                return new fi.fogmode.data.replay.ReplayDataSource(h.replay, h.clock).train(number, date);
            }
            public List<TrainStatus> trainsBetween(String from, String to, Instant after, int limit) {
                return List.of();
            }
        };
    }

    private static TrainStatus train(int number, LocalDate date, String from, String dep, String to, String arr) {
        List<StopTime> stops = List.of(
                new StopTime(from, StopTime.Type.DEPARTURE, Instant.parse(dep), null, null, "1", true, false),
                new StopTime(to, StopTime.Type.ARRIVAL, Instant.parse(arr), null, null, "2", true, false));
        return new TrainStatus(number, date, "T " + number, false, stops, Instant.parse(dep));
    }
}
