package app.railbridge.data.digitraffic;

/** The API could not be reached or returned something unusable. */
public class DigitrafficException extends RuntimeException {
    public DigitrafficException(String message) {
        super(message);
    }

    public DigitrafficException(String message, Throwable cause) {
        super(message, cause);
    }
}
