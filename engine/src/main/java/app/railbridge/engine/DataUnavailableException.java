package app.railbridge.engine;

/**
 * The data source has nothing for a train. The caller should keep its previous
 * {@link TrackerState} and try again on the next tick, rather than guess.
 */
public class DataUnavailableException extends RuntimeException {
    public DataUnavailableException(String message) {
        super(message);
    }
}
