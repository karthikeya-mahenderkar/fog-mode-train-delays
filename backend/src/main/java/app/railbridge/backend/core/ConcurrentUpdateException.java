package app.railbridge.backend.core;

/** Two writers raced on the same journey (e.g. a check and a "stop" request). The loser retries later. */
public class ConcurrentUpdateException extends RuntimeException {
    public ConcurrentUpdateException(String journeyId) {
        super("journey " + journeyId + " was changed by someone else");
    }
}
