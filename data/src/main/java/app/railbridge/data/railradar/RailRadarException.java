package app.railbridge.data.railradar;

import app.railbridge.engine.DataUnavailableException;

/** RailRadar could not be reached, refused the request, or our monthly quota is nearly used. */
public class RailRadarException extends DataUnavailableException {
    public RailRadarException(String message) {
        super(message);
    }
}
