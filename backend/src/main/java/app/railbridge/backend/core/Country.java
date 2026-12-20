package app.railbridge.backend.core;

import java.time.Duration;
import java.time.ZoneId;

/**
 * What differs between the railways we support. Everything else (the engine, the API, the page)
 * is shared.
 *
 * @param zone                 local time: train dates and the times shown on the page
 * @param defaultChangeMinutes suggested change time when the passenger doesn't choose one
 *                             (Finland: null = the station's own ~3–5 min; India: 10 min for footbridges)
 * @param maxConnection        longest gap between the two trains we accept as a connection
 * @param daysBack             how many days before today leg 1 may have started (long Indian runs)
 * @param source               who the live data comes from, shown on the page
 * @param checkEveryMinute     true: check every minute. false: few checks, to save a small API quota
 *                             (see {@link CheckCadence})
 */
public enum Country {
    FI("Finland", ZoneId.of("Europe/Helsinki"), null, Duration.ofHours(3), 1,
            "Fintraffic Digitraffic (official, open data)", true),
    IN("India", ZoneId.of("Asia/Kolkata"), 10, Duration.ofHours(6), 3,
            "RailRadar (crowdsourced GPS, approximate)", false);

    /** The passenger's change time, when they choose one. */
    public static final int MIN_CHANGE_MINUTES = 3;
    public static final int MAX_CHANGE_MINUTES = 15;

    private final String displayName;
    private final ZoneId zone;
    private final Integer defaultChangeMinutes;
    private final Duration maxConnection;
    private final int daysBack;
    private final String source;
    private final boolean checkEveryMinute;

    Country(String displayName, ZoneId zone, Integer defaultChangeMinutes, Duration maxConnection, int daysBack,
            String source, boolean checkEveryMinute) {
        this.displayName = displayName;
        this.zone = zone;
        this.defaultChangeMinutes = defaultChangeMinutes;
        this.maxConnection = maxConnection;
        this.daysBack = daysBack;
        this.source = source;
        this.checkEveryMinute = checkEveryMinute;
    }

    public String displayName() { return displayName; }
    public ZoneId zone() { return zone; }
    public Integer defaultChangeMinutes() { return defaultChangeMinutes; }
    public Duration maxConnection() { return maxConnection; }
    public int daysBack() { return daysBack; }
    public String source() { return source; }
    public boolean checkEveryMinute() { return checkEveryMinute; }

    /** "IN" or "in" → IN; null → FI (journeys saved before India existed). */
    public static Country of(String code) {
        if (code == null || code.isBlank()) {
            return FI;
        }
        try {
            return valueOf(code.strip().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new InvalidRequestException("country must be FI or IN.");
        }
    }
}
