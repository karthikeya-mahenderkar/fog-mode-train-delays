package app.railbridge.backend.core;

/** The passenger's input is wrong; the message is safe to show them. */
public class InvalidRequestException extends RuntimeException {
    public InvalidRequestException(String message) {
        super(message);
    }
}
