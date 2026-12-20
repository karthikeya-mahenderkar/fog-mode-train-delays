package fi.fogmode.engine.model;

import java.time.Duration;
import java.time.LocalDate;
import java.util.Objects;

/**
 * A two-leg trip: {@code origin} → (leg 1) → {@code transfer} → (leg 2) → {@code destination}.
 * Stations are Digitraffic short codes (e.g. "HKI", "PSL").
 *
 * <p>Each leg has its own departure date because a leg-2 train that starts after midnight
 * (Finnish time) belongs to the next day in Digitraffic.
 *
 * @param extraChangeTime the passenger's own extra time to change trains ("I walk slowly",
 *                        "I have luggage"), added to both the minimum and the planned change time.
 *                        Zero when not set.
 */
public record Journey(
        String id,
        String origin,
        int leg1Train,
        LocalDate leg1Date,
        String transfer,
        int leg2Train,
        LocalDate leg2Date,
        String destination,
        Duration extraChangeTime) {

    public Journey {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(leg1Date, "leg1Date");
        Objects.requireNonNull(transfer, "transfer");
        Objects.requireNonNull(leg2Date, "leg2Date");
        Objects.requireNonNull(destination, "destination");
        extraChangeTime = extraChangeTime == null ? Duration.ZERO : extraChangeTime;
        if (extraChangeTime.isNegative()) {
            throw new IllegalArgumentException("extraChangeTime must not be negative");
        }
    }

    /** A journey with no personal extra change time. */
    public Journey(String id, String origin, int leg1Train, LocalDate leg1Date, String transfer,
                   int leg2Train, LocalDate leg2Date, String destination) {
        this(id, origin, leg1Train, leg1Date, transfer, leg2Train, leg2Date, destination, Duration.ZERO);
    }

    public Journey withExtraChangeTime(Duration extra) {
        return new Journey(id, origin, leg1Train, leg1Date, transfer, leg2Train, leg2Date, destination, extra);
    }
}
