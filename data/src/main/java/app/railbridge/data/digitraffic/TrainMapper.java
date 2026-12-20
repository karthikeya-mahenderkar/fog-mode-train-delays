package app.railbridge.data.digitraffic;

import app.railbridge.engine.model.StopTime;
import app.railbridge.engine.model.TrainStatus;

import java.time.Instant;
import java.util.List;

/** Translates Digitraffic DTOs into the engine's model. Shared by the live client and replay. */
public final class TrainMapper {

    private TrainMapper() {
    }

    public static TrainStatus toStatus(TrainDto dto, Instant fetchedAt) {
        List<StopTime> stops = dto.timeTableRows().stream().map(TrainMapper::toStop).toList();
        return new TrainStatus(dto.trainNumber(), dto.departureDate(), label(dto), dto.cancelled(), stops, fetchedAt);
    }

    /** "P 8652" for commuter trains (line letter), "IC 27" for long-distance ones. */
    public static String label(TrainDto dto) {
        String prefix = (dto.commuterLineID() != null && !dto.commuterLineID().isBlank())
                ? dto.commuterLineID()
                : dto.trainType();
        return prefix == null ? String.valueOf(dto.trainNumber()) : prefix + " " + dto.trainNumber();
    }

    private static StopTime toStop(TimeTableRowDto row) {
        boolean passengerStop = row.trainStopping() && Boolean.TRUE.equals(row.commercialStop());
        return new StopTime(
                row.stationShortCode(),
                StopTime.Type.valueOf(row.type()),
                row.scheduledTime(),
                row.liveEstimateTime(),
                row.actualTime(),
                row.commercialTrack(),
                passengerStop,
                row.cancelled());
    }
}
