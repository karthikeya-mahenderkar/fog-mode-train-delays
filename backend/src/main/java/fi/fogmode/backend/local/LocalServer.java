package fi.fogmode.backend.local;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import fi.fogmode.backend.core.CheckService;
import fi.fogmode.backend.core.JourneyRecord;
import fi.fogmode.backend.core.JourneyService;
import fi.fogmode.backend.core.Station;
import fi.fogmode.backend.core.StationCatalog;
import fi.fogmode.backend.core.StationCatalogs;
import fi.fogmode.backend.core.TrainSearch;
import fi.fogmode.backend.lambda.ApiRouter;
import fi.fogmode.data.Json;
import fi.fogmode.data.digitraffic.DigitrafficClient;
import fi.fogmode.data.replay.ReplayDataSource;
import fi.fogmode.data.replay.ReplayFile;
import fi.fogmode.engine.JourneyMonitor;
import fi.fogmode.engine.TrainDataSource;
import fi.fogmode.engine.time.SettableClock;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * The whole app on your laptop, no AWS: the same {@link ApiRouter}, {@link JourneyService} and
 * {@link CheckService} as in Lambda, with an in-memory store, an outbox instead of email and a
 * local scheduler. It also serves the web page.
 *
 * <pre>
 * live   [port]                   real trains from Digitraffic, real time
 * replay [file] [speed] [port]    the delayed-Pasila replay; the clock waits at 18:05 Helsinki until
 *                                 you register, then runs {@code speed} times faster (default 20)
 * </pre>
 *
 * Extra local-only routes for the page: {@code GET /dev/info}, {@code GET /dev/outbox},
 * {@code POST /dev/confirm/{id}} (pretend to click the confirmation link).
 */
public final class LocalServer {

    private static final ObjectMapper JSON = Json.mapper();
    private static final Duration TICK = Duration.ofMillis(200);
    static final List<Station> REPLAY_STATIONS = List.of(
            new Station("HKI", "Helsinki"), new Station("HPL", "Huopalahti"), new Station("KE", "Kerava"),
            new Station("KRS", "Korso"), new Station("LPV", "Leppävaara"), new Station("ML", "Malmi"),
            new Station("OLK", "Oulunkylä"), new Station("PSL", "Pasila"), new Station("TKL", "Tikkurila"));

    private final Object lock = new Object(); // one request or tick at a time: simple and safe
    private final String mode;
    private final Clock clock;
    private final SettableClock simClock;     // replay only
    private final double speed;
    private final InMemoryJourneyStore store = new InMemoryJourneyStore();
    private final OutboxNotifier outbox;
    private final LocalScheduler scheduler = new LocalScheduler();
    private final JourneyService journeys;
    private final CheckService checks;
    private final ApiRouter router;
    private final Path web;

    private LocalServer(String mode, Clock clock, SettableClock simClock, double speed, TrainDataSource trains,
                        StationCatalog stations, Path web) {
        this.mode = mode;
        this.clock = clock;
        this.simClock = simClock;
        this.speed = speed;
        this.web = web.toAbsolutePath().normalize();
        this.outbox = new OutboxNotifier(clock);
        this.journeys = new JourneyService(trains, store, outbox, scheduler, clock);
        this.checks = new CheckService(store, outbox, scheduler, JourneyMonitor.withDefaults(trains, clock), clock);
        this.router = new ApiRouter(journeys, new TrainSearch(trains, clock), stations, clock, speed);
    }

    public static void main(String[] args) throws IOException {
        String mode = args.length > 0 ? args[0] : "replay";
        Path web = Path.of(System.getProperty("fog.web", "web"));
        DigitrafficClient digitraffic = new DigitrafficClient("fog-mode/0.1", Clock.systemUTC());
        LocalServer server;
        int port;
        if (mode.equals("live")) {
            port = args.length > 1 ? Integer.parseInt(args[1]) : 8080;
            Clock clock = Clock.systemUTC();
            server = new LocalServer("live", clock, null, 1.0, new DigitrafficClient("fog-mode/0.1", clock),
                    StationCatalogs.digitraffic(digitraffic, clock), web);
        } else if (mode.equals("replay")) {
            ReplayFile replay = ReplayFile.load(Path.of(args.length > 1 ? args[1] : "replays/delayed-pasila.json"));
            double speed = args.length > 2 ? Double.parseDouble(args[2]) : 20;
            port = args.length > 3 ? Integer.parseInt(args[3]) : 8080;
            SettableClock clock = new SettableClock(replay.start());
            server = new LocalServer("replay", clock, clock, speed, new ReplayDataSource(replay, clock),
                    () -> REPLAY_STATIONS, web);
        } else {
            System.err.println("usage: LocalServer live [port] | replay [file] [speed] [port]");
            System.exit(1);
            return;
        }
        server.start(port);
    }

    private void start(int port) throws IOException {
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        http.createContext("/", this::handle);
        http.setExecutor(Executors.newFixedThreadPool(4));
        http.start();
        Executors.newSingleThreadScheduledExecutor().scheduleAtFixedRate(this::tick,
                TICK.toMillis(), TICK.toMillis(), TimeUnit.MILLISECONDS);
        System.out.println("Fog Mode (" + mode + (simClock != null ? ", " + speed + "x" : "")
                + ") on http://localhost:" + port + "/");
    }

    /** The scheduler's heartbeat. In replay mode the clock only moves while a trip is being watched. */
    private void tick() {
        try {
            synchronized (lock) {
                if (simClock != null && !scheduler.isEmpty()) {
                    simClock.advance(Duration.ofMillis((long) (TICK.toMillis() * speed)));
                }
                scheduler.runDue(clock.instant(), id -> {
                    CheckService.Report r = checks.run(id);
                    System.out.println(clock.instant() + " check " + id + " " + r.outcome() + " " + r.state()
                            + (r.alertSubject() != null ? " -> " + r.alertSubject() : ""));
                });
            }
        } catch (RuntimeException e) {
            System.out.println("tick failed: " + e);
        }
    }

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String method = ex.getRequestMethod();
            String path = ex.getRequestURI().getPath();
            if (path.startsWith("/dev/")) {
                Object body;
                synchronized (lock) {
                    body = dev(method, path);
                }
                send(ex, body == null ? 404 : 200, "application/json",
                        JSON.writeValueAsBytes(body == null ? Map.of("error", "Not found.") : body));
                return;
            }
            if (path.equals("/stations") || path.equals("/trains") || path.startsWith("/journeys")) {
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                ApiRouter.Response r;
                synchronized (lock) {
                    r = router.handle(method, path, query(ex.getRequestURI().getRawQuery()), body);
                }
                send(ex, r.status(), "application/json", JSON.writeValueAsBytes(r.body()));
                return;
            }
            serveFile(ex, path);
        } catch (RuntimeException e) {
            System.out.println("ERROR " + e);
            send(ex, 500, "application/json", JSON.writeValueAsBytes(Map.of("error", "Something went wrong.")));
        }
    }

    private Object dev(String method, String path) {
        if (path.equals("/dev/info")) {
            return Map.of("mode", mode, "now", clock.instant().toString(), "clockRate", speed);
        }
        if (path.equals("/dev/outbox")) {
            return outbox.outbox();
        }
        if (path.startsWith("/dev/confirm/") && method.equals("POST")) {
            return store.find(path.substring("/dev/confirm/".length())).map((JourneyRecord r) -> {
                outbox.confirm(r.email());
                return (Object) Map.of("confirmed", true);
            }).orElse(null);
        }
        return null;
    }

    private void serveFile(HttpExchange ex, String path) throws IOException {
        if (path.equals("/config.js")) { // the page talks to this server, and knows it is local
            send(ex, 200, "text/javascript", ("window.FOG_CONFIG = {api: \"\", local: true, mode: \""
                    + mode + "\"};\n").getBytes(StandardCharsets.UTF_8));
            return;
        }
        Path file = web.resolve(path.equals("/") ? "index.html" : path.substring(1)).normalize();
        if (!file.startsWith(web) || !Files.isRegularFile(file)) { // no ../ escapes
            send(ex, 404, "text/plain", "Not found".getBytes(StandardCharsets.UTF_8));
            return;
        }
        try (InputStream in = Files.newInputStream(file)) {
            send(ex, 200, contentType(file), in.readAllBytes());
        }
    }

    private static String contentType(Path f) {
        String n = f.getFileName().toString();
        if (n.endsWith(".html")) return "text/html; charset=utf-8";
        if (n.endsWith(".css")) return "text/css; charset=utf-8";
        if (n.endsWith(".js")) return "text/javascript; charset=utf-8";
        if (n.endsWith(".svg")) return "image/svg+xml";
        return "application/octet-stream";
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> q = new HashMap<>();
        if (raw == null || raw.isEmpty()) {
            return q;
        }
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            String k = eq < 0 ? pair : pair.substring(0, eq);
            String v = eq < 0 ? "" : pair.substring(eq + 1);
            q.put(URLDecoder.decode(k, StandardCharsets.UTF_8), URLDecoder.decode(v, StandardCharsets.UTF_8));
        }
        return q;
    }

    private static void send(HttpExchange ex, int status, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }
}
