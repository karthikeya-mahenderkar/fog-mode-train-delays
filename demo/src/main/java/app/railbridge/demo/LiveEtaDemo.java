package app.railbridge.demo;

import app.railbridge.data.digitraffic.DigitrafficClient;
import app.railbridge.data.digitraffic.TrainDto;
import app.railbridge.data.digitraffic.TrainMapper;
import app.railbridge.engine.model.StopTime;
import app.railbridge.engine.model.TrainStatus;
import app.railbridge.engine.time.TimeDisplay;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Prints live ETAs at a station from the real Digitraffic API.
 *
 * <pre>
 *   ./railbridge live-eta              commuter trains arriving at Pasila (PSL)
 *   ./railbridge live-eta HKI          commuter trains arriving at Helsinki
 *   ./railbridge live-eta PSL 8652     one train (today, Finnish date) at Pasila
 * </pre>
 */
public final class LiveEtaDemo {

    public static void main(String[] args) {
        String station = args.length > 0 ? args[0].toUpperCase() : "PSL";
        Clock clock = Clock.systemUTC();
        DigitrafficClient client = new DigitrafficClient(Demo.USER_AGENT, clock);
        Instant now = clock.instant();

        System.out.println("Live arrivals at " + station + ", checked " + TimeDisplay.dateTime(now));
        System.out.println();

        List<TrainDto> trains;
        if (args.length > 1) {
            // Digitraffic dates are Finnish local dates: after 22:00 UTC "today" in Helsinki is tomorrow in UTC terms.
            LocalDate today = LocalDate.now(clock.withZone(TimeDisplay.TRAIN_ZONE));
            int number = Integer.parseInt(args[1]);
            trains = client.trainDto(number, today).stream().toList();
            if (trains.isEmpty()) {
                System.out.println("Train " + number + " is not running on " + today + ".");
                return;
            }
        } else {
            trains = client.arrivingAt(station, 5, true);
        }

        List<Map.Entry<TrainStatus, StopTime>> upcoming = trains.stream()
                .map(dto -> TrainMapper.toStatus(dto, now))
                .flatMap(t -> nextArrival(t, station).map(a -> Map.entry(t, a)).stream())
                .sorted(Comparator.comparing(e -> e.getValue().best()))
                .toList();
        upcoming.forEach(e -> print(e.getKey(), e.getValue(), now));
        if (upcoming.isEmpty()) {
            System.out.println("No upcoming passenger arrivals found at " + station + ".");
        }
    }

    /** The next arrival at the station that has not happened yet (ring lines call twice), else the last one. */
    private static Optional<StopTime> nextArrival(TrainStatus train, String station) {
        List<StopTime> arrivals = train.stops().stream()
                .filter(s -> s.type() == StopTime.Type.ARRIVAL && s.passengerStop() && s.station().equals(station))
                .toList();
        return arrivals.stream().filter(s -> s.actual() == null).findFirst()
                .or(() -> arrivals.isEmpty() ? Optional.empty() : Optional.of(arrivals.getLast()));
    }

    private static void print(TrainStatus train, StopTime arrival, Instant now) {
        long delay = Duration.between(arrival.scheduled(), arrival.best()).toMinutes();
        String source = switch (arrival.quality()) {
            case ACTUAL -> "arrived";
            case LIVE_ESTIMATE -> "live estimate";
            case SCHEDULE_ONLY -> "timetable only";
        };
        System.out.printf("%-8s timetable %s%n", train.label(), TimeDisplay.time(arrival.scheduled(), now));
        System.out.printf("%-8s ETA       %s   (%+d min, %s)%n", "", TimeDisplay.time(arrival.best(), now), delay, source);
        System.out.printf("%-8s track %s, last position report %s%n%n", "",
                arrival.track() == null ? "unknown" : arrival.track(),
                train.lastReportedAt().map(t -> ago(t, now)).orElse("none yet"));
    }

    /** Our clock and Digitraffic's can differ by a few seconds, so clamp at zero. */
    private static String ago(Instant t, Instant now) {
        long minutes = Math.max(0, Duration.between(t, now).toMinutes());
        return minutes + " min ago";
    }
}
