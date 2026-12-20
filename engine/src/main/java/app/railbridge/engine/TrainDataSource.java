package app.railbridge.engine;

import app.railbridge.engine.model.TrainStatus;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * Where train data comes from. The engine depends only on this interface; the live Digitraffic
 * client and the recorded-replay source both implement it, so the demo can swap them freely.
 */
public interface TrainDataSource {

    /** One train by number and departure date (Finnish local date at its origin). */
    Optional<TrainStatus> train(int number, LocalDate departureDate);

    /** Trains from {@code from} to {@code to} departing {@code from} at or after {@code after}, earliest first. */
    List<TrainStatus> trainsBetween(String from, String to, Instant after, int limit);
}
