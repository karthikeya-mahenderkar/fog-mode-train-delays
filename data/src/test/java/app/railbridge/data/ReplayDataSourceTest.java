package app.railbridge.data;

import app.railbridge.data.digitraffic.TimeTableRowDto;
import app.railbridge.data.digitraffic.TrainDto;
import app.railbridge.data.replay.ReplayDataSource;
import app.railbridge.data.replay.ReplayFile;
import app.railbridge.engine.model.Journey;
import app.railbridge.engine.model.TrainStatus;
import app.railbridge.engine.time.SettableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReplayDataSourceTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 17);

    private static Instant t(String hhmm) {
        return Instant.parse(DAY + "T" + hhmm + ":00Z");
    }

    private static TrainDto train(int number, String depPsl, String estPsl) {
        return new TrainDto(number, DAY, "HL", "U", false, 1, List.of(
                new TimeTableRowDto("PSL", "DEPARTURE", true, true, "3", false, t(depPsl), t(estPsl), null),
                new TimeTableRowDto("LPV", "ARRIVAL", true, true, "1", false, t("17:00"), null, null)));
    }

    private static ReplayFile replay() {
        Journey j = new Journey("j", "KE", 1, DAY, "PSL", 2, DAY, "LPV");
        return new ReplayFile("test", j, t("16:00"), t("16:30"), List.of(
                new ReplayFile.Frame(t("16:10"), List.of(train(2, "16:38", "16:40"))),   // listed out of order
                new ReplayFile.Frame(t("16:00"), List.of(train(2, "16:38", "16:38"), train(3, "16:48", "16:48")))));
    }

    @Test
    @DisplayName("Serves the latest frame at or before the clock; fetchedAt is the frame time")
    void servesLatestFrame() {
        SettableClock clock = new SettableClock(t("16:05"));
        ReplayDataSource source = new ReplayDataSource(replay(), clock);

        TrainStatus early = source.train(2, DAY).orElseThrow();
        assertEquals(t("16:38"), early.stops().getFirst().liveEstimate());
        assertEquals(t("16:00"), early.fetchedAt());

        clock.set(t("16:25")); // no new frame since 16:10: data is now 15 min old
        TrainStatus later = source.train(2, DAY).orElseThrow();
        assertEquals(t("16:40"), later.stops().getFirst().liveEstimate());
        assertEquals(t("16:10"), later.fetchedAt());
    }

    @Test
    @DisplayName("Before the first frame there is no data")
    void nothingBeforeFirstFrame() {
        ReplayDataSource source = new ReplayDataSource(replay(), new SettableClock(t("15:00")));
        assertTrue(source.train(2, DAY).isEmpty());
    }

    @Test
    @DisplayName("trainsBetween filters by departure time and sorts")
    void trainsBetween() {
        ReplayDataSource source = new ReplayDataSource(replay(), new SettableClock(t("16:05")));

        List<TrainStatus> after = source.trainsBetween("PSL", "LPV", t("16:40"), 5);

        assertEquals(List.of(3), after.stream().map(TrainStatus::number).toList());
    }

    @Test
    @DisplayName("Round-trips through JSON (the replay file format)")
    void roundTrip() throws Exception {
        Path file = Files.createTempFile("replay", ".json");
        try {
            replay().save(file);
            ReplayFile loaded = ReplayFile.load(file);
            assertEquals(2, loaded.frames().size());
            assertEquals(t("16:00"), loaded.frames().getFirst().capturedAt());
            assertEquals("LPV", loaded.journey().destination());
        } finally {
            Files.deleteIfExists(file);
        }
    }
}
