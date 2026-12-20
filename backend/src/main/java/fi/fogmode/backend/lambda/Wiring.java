package fi.fogmode.backend.lambda;

import fi.fogmode.backend.aws.DynamoJourneyStore;
import fi.fogmode.backend.aws.EventBridgeCheckScheduler;
import fi.fogmode.backend.aws.SnsNotifier;
import fi.fogmode.backend.core.CheckService;
import fi.fogmode.backend.core.JourneyService;
import fi.fogmode.backend.core.JourneyStore;
import fi.fogmode.backend.core.StationCatalog;
import fi.fogmode.backend.core.StationCatalogs;
import fi.fogmode.backend.core.TrainSearch;
import fi.fogmode.data.digitraffic.DigitrafficClient;
import fi.fogmode.engine.JourneyMonitor;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.scheduler.SchedulerClient;
import software.amazon.awssdk.services.sns.SnsClient;

import java.time.Clock;

/**
 * Builds the real objects once per Lambda container, from environment variables set by the SAM
 * template. Warm invocations reuse the clients (and their connections).
 */
final class Wiring {

    private static Wiring instance;

    private final Clock clock = Clock.systemUTC();
    private final Region region = Region.of(env("AWS_REGION"));
    private final DigitrafficClient trains = new DigitrafficClient(env("DIGITRAFFIC_USER"), clock);
    private final JourneyStore store = new DynamoJourneyStore(
            DynamoDbClient.builder().region(region).httpClient(UrlConnectionHttpClient.create()).build(),
            env("TABLE_NAME"));
    private final SnsNotifier notifier = new SnsNotifier(
            SnsClient.builder().region(region).httpClient(UrlConnectionHttpClient.create()).build(),
            env("TOPIC_ARN"));
    private final EventBridgeCheckScheduler scheduler = new EventBridgeCheckScheduler(
            SchedulerClient.builder().region(region).httpClient(UrlConnectionHttpClient.create()).build(),
            env("SCHEDULE_GROUP"), optionalEnv("CHECK_FUNCTION_ARN"), optionalEnv("SCHEDULER_ROLE_ARN"));

    static synchronized Wiring get() {
        if (instance == null) {
            instance = new Wiring();
        }
        return instance;
    }

    private final StationCatalog stations = StationCatalogs.digitraffic(trains, clock);

    ApiRouter apiRouter() {
        return new ApiRouter(new JourneyService(trains, store, notifier, scheduler, clock),
                new TrainSearch(trains, clock), stations, clock, 1.0);
    }

    CheckService checkService() {
        return new CheckService(store, notifier, scheduler, JourneyMonitor.withDefaults(trains, clock), clock);
    }

    private static String env(String name) {
        String v = System.getenv(name);
        if (v == null || v.isBlank()) {
            throw new IllegalStateException("missing environment variable " + name);
        }
        return v;
    }

    /** Only the API function creates schedules, so only it needs these two. */
    private static String optionalEnv(String name) {
        return System.getenv(name);
    }
}
