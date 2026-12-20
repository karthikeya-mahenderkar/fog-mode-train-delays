package app.railbridge.demo;

import app.railbridge.data.digitraffic.DigitrafficClient;
import app.railbridge.data.digitraffic.DigitrafficException;
import app.railbridge.data.digitraffic.TrainDto;
import app.railbridge.data.replay.ReplayFile;
import app.railbridge.engine.model.Journey;
import app.railbridge.engine.time.TimeDisplay;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Records a real journey into a replay file, polling once a minute. The file is rewritten after
 * every frame, so stopping with Ctrl-C keeps everything recorded so far.
 *
 * <pre>
 *   ./railbridge record KE 9671 PSL 8573 LPV 40 replays/my-trip.json
 * </pre>
 */
public final class RecordReplay {

    private static final Duration POLL = Duration.ofMinutes(1);

    public static void main(String[] args) throws Exception {
        if (args.length != 7) {
            System.err.println("usage: record <origin> <leg1-train> <transfer> <leg2-train> <destination> <minutes> <out.json>");
            System.exit(2);
        }
        Clock clock = Clock.systemUTC();
        LocalDate today = LocalDate.now(clock.withZone(TimeDisplay.TRAIN_ZONE));
        Journey journey = new Journey("recorded", args[0].toUpperCase(), Integer.parseInt(args[1]), today,
                args[2].toUpperCase(), Integer.parseInt(args[3]), today, args[4].toUpperCase());
        int minutes = Integer.parseInt(args[5]);
        Path out = Path.of(args[6]);
        DigitrafficClient client = new DigitrafficClient(Demo.USER_AGENT, clock);

        List<ReplayFile.Frame> frames = new ArrayList<>();
        Instant start = clock.instant();
        for (int i = 0; i < minutes; i++) {
            Instant now = clock.instant();
            try {
                Map<Integer, TrainDto> trains = new LinkedHashMap<>();
                client.trainDto(journey.leg1Train(), today).ifPresent(t -> trains.put(t.trainNumber(), t));
                client.trainDto(journey.leg2Train(), today).ifPresent(t -> trains.put(t.trainNumber(), t));
                client.trainsBetweenDtos(journey.transfer(), journey.destination(), now, 6)
                        .forEach(t -> trains.putIfAbsent(t.trainNumber(), t));
                frames.add(new ReplayFile.Frame(now, List.copyOf(trains.values())));
                new ReplayFile("Recorded " + TimeDisplay.dateTime(start), journey, start,
                        now.plus(Duration.ofMinutes(5)), frames).save(out);
                System.out.println(TimeDisplay.time(now) + "  frame " + frames.size() + " (" + trains.size() + " trains)");
            } catch (DigitrafficException e) {
                System.out.println(TimeDisplay.time(now) + "  poll failed: " + e.getMessage() + " (gap in recording)");
            }
            Thread.sleep(POLL.toMillis());
        }
        System.out.println("Saved " + out);
    }
}
