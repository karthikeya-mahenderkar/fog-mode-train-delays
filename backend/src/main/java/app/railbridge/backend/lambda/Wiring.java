package app.railbridge.backend.lambda;

import app.railbridge.backend.core.CheckService;
import app.railbridge.backend.core.JourneyService;
import app.railbridge.backend.core.JourneyStore;
import app.railbridge.backend.core.LiveRailways;
import app.railbridge.backend.core.OpenMeteoWeather;
import app.railbridge.backend.core.Railways;
import app.railbridge.backend.core.WeatherService;
import app.railbridge.data.weather.OpenMeteoClient;
import app.railbridge.backend.aws.DynamoJourneyStore;
import app.railbridge.backend.aws.EventBridgeCheckScheduler;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.scheduler.SchedulerClient;

import java.time.Clock;

/**
 * Builds the real objects once per Lambda container, from environment variables set by the SAM
 * template. Warm invocations reuse the clients (and their connections).
 */
final class Wiring {

    private static Wiring instance;

    private final Clock clock = Clock.systemUTC();
    private final Region region = Region.of(env("AWS_REGION"));
    private final Railways railways = LiveRailways.create(env("DIGITRAFFIC_USER"), optionalEnv("RAILRADAR_API_KEY"), clock);
    private final WeatherService weather = new OpenMeteoWeather(new OpenMeteoClient(), clock);
    private final JourneyStore store = new DynamoJourneyStore(
            DynamoDbClient.builder().region(region).httpClient(UrlConnectionHttpClient.create()).build(),
            env("TABLE_NAME"));
    private final EventBridgeCheckScheduler scheduler = new EventBridgeCheckScheduler(
            SchedulerClient.builder().region(region).httpClient(UrlConnectionHttpClient.create()).build(),
            env("SCHEDULE_GROUP"), optionalEnv("CHECK_FUNCTION_ARN"), optionalEnv("SCHEDULER_ROLE_ARN"));

    static synchronized Wiring get() {
        if (instance == null) {
            instance = new Wiring();
        }
        return instance;
    }

    ApiRouter apiRouter() {
        return new ApiRouter(new JourneyService(railways, store, scheduler, clock), checkService(), railways, clock, 1.0);
    }

    CheckService checkService() {
        return new CheckService(store, scheduler, railways, weather, clock);
    }

    private static String env(String name) {
        String v = System.getenv(name);
        if (v == null || v.isBlank()) {
            throw new IllegalStateException("missing environment variable " + name);
        }
        return v;
    }

    /** Only the API function creates schedules, so only it needs those two; RAILRADAR_API_KEY is optional. */
    private static String optionalEnv(String name) {
        return System.getenv(name);
    }
}
