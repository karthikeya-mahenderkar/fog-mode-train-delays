package app.railbridge.data.railradar;

import com.fasterxml.jackson.databind.JsonNode;
import app.railbridge.engine.model.StopTime;
import app.railbridge.engine.model.TrainStatus;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Turns RailRadar JSON into the engine's {@link TrainStatus}, so the engine works the same for
 * India as for Finland.
 *
 * <p>Live train ({@code GET /v1/trains/{number}/live}): each stop in {@code route} has scheduled
 * times, and {@code actualArrival}/{@code actualDeparture} with a {@code provenance}:
 * <ul>
 *   <li>stops the train has already passed ({@code status: departed}): those times happened, so they
 *       become <b>actual</b> times;</li>
 *   <li>stops still ahead ({@code status: upcoming}, {@code provenance: predicted}): RailRadar's
 *       forecast, so they become <b>live estimates</b>;</li>
 *   <li>no times at all: timetable only.</li>
 * </ul>
 * Only halts are kept (passengers can't board where the train doesn't stop). {@code platform}
 * becomes the track. {@code lastUpdatedAt} is the last GPS report, used for "how old is this data".
 */
final class RailRadarMapper {

    static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private RailRadarMapper() {
    }

    static String label(String number, String name) {
        return name == null || name.isBlank() ? number : number + " " + name.strip();
    }

    /** {@code data} of the live endpoint. */
    static TrainStatus live(JsonNode data, int number, LocalDate requestedDate, Instant fetchedAt) {
        LocalDate startDate = date(data.path("startDate")).orElse(requestedDate);
        List<StopTime> stops = new ArrayList<>();
        JsonNode route = data.path("route");
        int last = route.size() - 1;
        for (int i = 0; i <= last; i++) {
            JsonNode s = route.get(i);
            if (!s.path("isHalt").asBoolean(false) && i != 0 && i != last) {
                continue;
            }
            String station = s.path("stationCode").asText();
            String status = s.path("status").asText("").toLowerCase(Locale.ROOT);
            boolean passed = status.equals("departed");
            boolean here = status.equals("arrived") || status.equals("at-station");
            String platform = text(s.path("platform"));

            Optional<Instant> schArr = instant(s.path("scheduledArrival"));
            Optional<Instant> schDep = instant(s.path("scheduledDeparture"));
            Optional<Instant> arr = instant(s.path("actualArrival"));
            Optional<Instant> dep = instant(s.path("actualDeparture"));
            if (schArr.isPresent() && i != 0) {
                boolean happened = passed || here;
                stops.add(new StopTime(station, StopTime.Type.ARRIVAL, schArr.get(),
                        happened ? null : arr.orElse(null), happened ? arr.orElse(null) : null,
                        platform, true, false));
            }
            if (schDep.isPresent() && i != last) {
                stops.add(new StopTime(station, StopTime.Type.DEPARTURE, schDep.get(),
                        passed ? null : dep.orElse(null), passed ? dep.orElse(null) : null,
                        platform, true, false));
            }
        }
        Instant reportedAt = data.path("isLive").asBoolean(false) ? instant(data.path("lastUpdatedAt")).orElse(null) : null;
        return new TrainStatus(number, startDate, label(data.path("trainNumber").asText(Integer.toString(number)),
                data.path("trainName").asText(null)), cancelled(data), stops, fetchedAt, reportedAt);
    }

    /**
     * One row of {@code GET /v1/trains/between/{from}/{to}?date=&live=true}: the ride from {@code from}
     * to {@code to} as a two-stop train. Times are "HH:MM" plus a day number counted from the
     * train's start ({@code day: 2} = the day after it started).
     *
     * @param date the date the train is at {@code from} (what we asked for)
     */
    static Optional<TrainStatus> between(JsonNode row, LocalDate date, Instant fetchedAt) {
        JsonNode train = row.path("train"), from = row.path("from"), to = row.path("to"), live = row.path("live");
        Optional<LocalTime> depTime = time(from.path("departure")), arrTime = time(to.path("arrival"));
        if (depTime.isEmpty() || arrTime.isEmpty()) {
            return Optional.empty();
        }
        int fromDay = from.path("day").asInt(1), toDay = to.path("day").asInt(fromDay);
        LocalDate startDate = date(live.path("startDate")).orElse(date.minusDays(fromDay - 1L));
        Instant dep = startDate.plusDays(fromDay - 1L).atTime(depTime.get()).atZone(IST).toInstant();
        Instant arr = startDate.plusDays(toDay - 1L).atTime(arrTime.get()).atZone(IST).toInstant();

        String type = live.path("type").asText("").toLowerCase(Locale.ROOT);
        boolean departed = type.equals("departed");
        boolean cancelled = type.equals("cancelled");
        Long delay = live.hasNonNull("delayMinutes") ? live.get("delayMinutes").asLong() : null;
        Instant depActual = departed ? instant(live.path("departedAt")).orElse(null) : null;
        Instant depEstimate = !departed && delay != null ? dep.plusSeconds(Math.max(0, delay) * 60) : null;
        Instant arrEstimate = delay != null ? arr.plusSeconds(Math.max(0, delay) * 60) : null;

        int number;
        try {
            number = Integer.parseInt(train.path("number").asText());
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
        List<StopTime> stops = List.of(
                new StopTime(from.path("code").asText(), StopTime.Type.DEPARTURE, dep, depEstimate, depActual,
                        null, true, cancelled),
                new StopTime(to.path("code").asText(), StopTime.Type.ARRIVAL, arr, arrEstimate, null,
                        null, true, cancelled));
        return Optional.of(new TrainStatus(number, startDate, label(train.path("number").asText(),
                train.path("name").asText(null)), cancelled, stops, fetchedAt));
    }

    /** A whole-run cancellation. Partial cancellations and diversions are not handled yet. */
    private static boolean cancelled(JsonNode data) {
        if ("cancelled".equalsIgnoreCase(data.path("status").asText(""))) {
            return true;
        }
        for (JsonNode e : data.path("exceptions")) {
            String type = e.path("type").asText(e.path("kind").asText("")).toLowerCase(Locale.ROOT);
            if (type.equals("cancelled") || type.equals("cancellation") || type.equals("full-cancellation")) {
                return true;
            }
        }
        return false;
    }

    private static Optional<Instant> instant(JsonNode n) {
        String s = text(n);
        return s == null ? Optional.empty() : Optional.of(OffsetDateTime.parse(s).toInstant());
    }

    private static Optional<LocalDate> date(JsonNode n) {
        String s = text(n);
        return s == null ? Optional.empty() : Optional.of(LocalDate.parse(s));
    }

    private static Optional<LocalTime> time(JsonNode n) {
        String s = text(n);
        return s == null ? Optional.empty() : Optional.of(LocalTime.parse(s));
    }

    private static String text(JsonNode n) {
        return n == null || n.isNull() || n.isMissingNode() || n.asText().isBlank() ? null : n.asText();
    }
}
