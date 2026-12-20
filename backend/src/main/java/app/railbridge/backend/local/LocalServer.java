package app.railbridge.backend.local;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import app.railbridge.backend.core.CheckService;
import app.railbridge.backend.core.JourneyService;
import app.railbridge.backend.core.Country;
import app.railbridge.backend.core.LiveRailways;
import app.railbridge.backend.core.OpenMeteoWeather;
import app.railbridge.backend.core.Railway;
import app.railbridge.backend.core.Railways;
import app.railbridge.backend.core.Station;
import app.railbridge.backend.core.WeatherService;
import app.railbridge.backend.lambda.ApiRouter;
import app.railbridge.data.Json;
import app.railbridge.data.replay.ReplayDataSource;
import app.railbridge.data.replay.ReplayFile;
import app.railbridge.data.weather.OpenMeteoClient;
import app.railbridge.engine.time.SettableClock;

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
 * {@link CheckService} as in Lambda, with an in-memory store and a local scheduler. It also serves the web page.
 *
 * <pre>
 * live   [port]                   real trains, real time: Finland (Digitraffic), and India (RailRadar)
 *                                 when a key is in RAILRADAR_API_KEY or ~/.config/railbridge/railradar.key
 * replay [file] [speed] [port]    the delayed-Pasila replay; the clock waits at 18:05 Helsinki until
 *                                 you register, then runs {@code speed} times faster (default 20)
 * </pre>
 *
 * Extra local-only route for the page: {@code GET /dev/info}.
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
    private final LocalScheduler scheduler = new LocalScheduler();
    private final JourneyService journeys;
    private final CheckService checks;
    private final ApiRouter router;
    private final Path web;

    private LocalServer(String mode, Clock clock, SettableClock simClock, double speed, Railways railways,
                        WeatherService weather, Path web) {
        this.mode = mode;
        this.clock = clock;
        this.simClock = simClock;
        this.speed = speed;
        this.web = web.toAbsolutePath().normalize();
        this.journeys = new JourneyService(railways, store, scheduler, clock);
        this.checks = new CheckService(store, scheduler, railways, weather, clock);
        this.router = new ApiRouter(journeys, checks, railways, clock, speed);
    }

    public static void main(String[] args) throws IOException {
        String mode = args.length > 0 ? args[0] : "replay";
        Path web = Path.of(System.getProperty("fog.web", "web"));
        LocalServer server;
        int port;
        if (mode.equals("live")) {
            port = args.length > 1 ? Integer.parseInt(args[1]) : 8080;
            Clock clock = Clock.systemUTC();
            String key = railRadarKey();
            System.out.println(key == null ? "India: off (no RailRadar key found)" : "India: on (RailRadar)");
            server = new LocalServer("live", clock, null, 1.0, LiveRailways.create("railbridge/0.1", key, clock),
                    new OpenMeteoWeather(new OpenMeteoClient(), clock), web);
        } else if (mode.equals("replay")) {
            ReplayFile replay = ReplayFile.load(Path.of(args.length > 1 ? args[1] : "replays/delayed-pasila.json"));
            double speed = args.length > 2 ? Double.parseDouble(args[2]) : 20;
            port = args.length > 3 ? Integer.parseInt(args[3]) : 8080;
            SettableClock clock = new SettableClock(replay.start());
            server = new LocalServer("replay", clock, clock, speed,
                    Railways.of(Railway.of(Country.FI, new ReplayDataSource(replay, clock), () -> REPLAY_STATIONS, clock)),
                    WeatherService.NONE, web);
        } else {
            System.err.println("usage: LocalServer live [port] | replay [file] [speed] [port]");
            System.exit(1);
            return;
        }
        server.start(port);
    }

    /** From RAILRADAR_API_KEY, else ~/.config/railbridge/railradar.key (kept out of the repo); null if neither. */
    static String railRadarKey() {
        String env = System.getenv("RAILRADAR_API_KEY");
        if (env != null && !env.isBlank()) {
            return env.strip();
        }
        Path file = Path.of(System.getProperty("user.home"), ".config", "railbridge", "railradar.key");
        try {
            return Files.isRegularFile(file) ? Files.readString(file).strip() : null;
        } catch (IOException e) {
            return null;
        }
    }

    private void start(int port) throws IOException {
        HttpServer http = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        http.createContext("/", this::handle);
        http.setExecutor(Executors.newFixedThreadPool(4));
        http.start();
        Executors.newSingleThreadScheduledExecutor().scheduleAtFixedRate(this::tick,
                TICK.toMillis(), TICK.toMillis(), TimeUnit.MILLISECONDS);
        System.out.println("Railbridge (" + mode + (simClock != null ? ", " + speed + "x" : "")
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
                    System.out.println(clock.instant() + " check " + id + " " + r.outcome() + " " + r.state());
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
            if (path.equals("/countries") || path.equals("/stations") || path.equals("/trains") || path.equals("/estimate")
                    || path.startsWith("/journeys")) {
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
