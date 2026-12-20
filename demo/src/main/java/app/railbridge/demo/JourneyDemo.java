package app.railbridge.demo;

import app.railbridge.data.digitraffic.DigitrafficClient;
import app.railbridge.data.replay.ReplayDataSource;
import app.railbridge.data.replay.ReplayFile;
import app.railbridge.engine.CheckResult;
import app.railbridge.engine.DataUnavailableException;
import app.railbridge.engine.JourneyMonitor;
import app.railbridge.engine.TrackerState;
import app.railbridge.engine.model.Journey;
import app.railbridge.engine.time.SettableClock;
import app.railbridge.engine.time.TimeDisplay;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Runs the full engine on a journey.
 *
 * <pre>
 *   ./railbridge journey replay replays/delayed-pasila.json
 *   ./railbridge journey live KE 9671 PSL 8573 LPV      (one check, today's trains)
 *   ./railbridge journey live KE 9671 PSL 8573 LPV 2    (same, +2 min personal change time)
 * </pre>
 *
 * Both modes use the same {@link JourneyMonitor}; only the {@code TrainDataSource} and clock differ.
 */
public final class JourneyDemo {

    public static void main(String[] args) throws Exception {
        if (args.length >= 2 && args[0].equals("replay")) {
            replay(Path.of(args[1]), args.length > 2 ? Long.parseLong(args[2]) : 150);
        } else if ((args.length == 6 || args.length == 7) && args[0].equals("live")) {
            live(args);
        } else {
            System.err.println("""
                    usage:
                      journey replay <file.json> [ms-per-minute]
                      journey live <origin> <leg1-train> <transfer> <leg2-train> <destination> [extra-minutes]""");
            System.exit(2);
        }
    }

    private static void replay(Path file, long msPerMinute) throws Exception {
        ReplayFile replay = ReplayFile.load(file);
        SettableClock clock = new SettableClock(replay.start());
        JourneyMonitor monitor = JourneyMonitor.withDefaults(new ReplayDataSource(replay, clock), clock);

        System.out.println("Replay: " + replay.description());
        System.out.println();
        TrackerState state = TrackerState.initial();
        for (Instant t = replay.start(); !t.isAfter(replay.end()); t = t.plus(Duration.ofMinutes(1))) {
            clock.set(t);
            try {
                CheckResult r = monitor.check(replay.journey(), state);
                state = r.tracker();
                System.out.println(Demo.summary(r));
                r.alert().ifPresent(Demo::printAlert);
            } catch (DataUnavailableException e) {
                System.out.println(TimeDisplay.time(t) + " | " + e.getMessage() + " (state kept)");
            }
            Thread.sleep(msPerMinute);
        }
    }

    private static void live(String[] a) {
        Clock clock = Clock.systemUTC();
        LocalDate today = LocalDate.now(clock.withZone(TimeDisplay.TRAIN_ZONE));
        Journey journey = new Journey("live", a[1].toUpperCase(), Integer.parseInt(a[2]), today,
                a[3].toUpperCase(), Integer.parseInt(a[4]), today, a[5].toUpperCase(),
                Duration.ofMinutes(a.length > 6 ? Long.parseLong(a[6]) : 0));
        JourneyMonitor monitor = JourneyMonitor.withDefaults(new DigitrafficClient(Demo.USER_AGENT, clock), clock);

        CheckResult r = monitor.check(journey, TrackerState.initial());
        System.out.println(Demo.summary(r));
        r.assessment().notes().forEach(n -> System.out.println("  note: " + n));
        r.alert().ifPresentOrElse(Demo::printAlert, () -> System.out.println("Connection looks SAFE: no alert."));
    }
}
