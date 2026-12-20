package fi.fogmode.data.replay;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import fi.fogmode.data.Json;
import fi.fogmode.data.digitraffic.TrainDto;
import fi.fogmode.engine.model.Journey;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * A recorded journey: a series of frames, each holding the Digitraffic train JSON exactly as it
 * looked at {@code capturedAt}. Gaps between frames are deliberate: they are the "patchy updates".
 *
 * @param start / end  the time window the demo should play
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ReplayFile(String description, Journey journey, Instant start, Instant end, List<Frame> frames) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Frame(Instant capturedAt, List<TrainDto> trains) {
    }

    public ReplayFile {
        frames = frames.stream().sorted(Comparator.comparing(Frame::capturedAt)).toList();
    }

    public static ReplayFile load(Path path) throws IOException {
        return Json.mapper().readValue(path.toFile(), ReplayFile.class);
    }

    public void save(Path path) throws IOException {
        Json.mapper().writerWithDefaultPrettyPrinter().writeValue(path.toFile(), this);
    }
}
