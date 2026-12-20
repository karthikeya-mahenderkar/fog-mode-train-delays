package app.railbridge.engine.time;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * The only place that turns {@link Instant}s into text. All logic stays in UTC; this class shows
 * each time in the train's local zone and the user's home zone, e.g. "18:42 Helsinki / 22:12 IST".
 *
 * <p>To change zones or labels, edit the constants below.
 */
public final class TimeDisplay {

    public static final ZoneId TRAIN_ZONE = ZoneId.of("Europe/Helsinki");
    public static final String TRAIN_LABEL = "Helsinki";
    public static final ZoneId USER_ZONE = ZoneId.of("Asia/Kolkata");
    public static final String USER_LABEL = "IST";

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.ENGLISH);

    private TimeDisplay() {
    }

    /** "18:42 Helsinki / 22:12 IST". */
    public static String time(Instant t) {
        return TIME.format(t.atZone(TRAIN_ZONE)) + " " + TRAIN_LABEL
                + " / " + TIME.format(t.atZone(USER_ZONE)) + " " + USER_LABEL;
    }

    /**
     * Like {@link #time(Instant)}, but marks a zone with "(+1d)" / "(-1d)" when {@code t} falls on a
     * different calendar day than {@code reference} in that zone. Used in alerts, where
     * {@code reference} is the time of the check, so a connection after midnight is unambiguous.
     */
    public static String time(Instant t, Instant reference) {
        return part(t, reference, TRAIN_ZONE, TRAIN_LABEL) + " / " + part(t, reference, USER_ZONE, USER_LABEL);
    }

    /** "Thu 17 Dec 18:42 Helsinki / Thu 17 Dec 22:12 IST". */
    public static String dateTime(Instant t) {
        return DATE_TIME.format(t.atZone(TRAIN_ZONE)) + " " + TRAIN_LABEL
                + " / " + DATE_TIME.format(t.atZone(USER_ZONE)) + " " + USER_LABEL;
    }

    private static String part(Instant t, Instant reference, ZoneId zone, String label) {
        ZonedDateTime local = t.atZone(zone);
        LocalDate refDay = reference.atZone(zone).toLocalDate();
        long dayDiff = local.toLocalDate().toEpochDay() - refDay.toEpochDay();
        String suffix = dayDiff == 0 ? "" : String.format(" (%+dd)", dayDiff);
        return TIME.format(local) + " " + label + suffix;
    }
}
