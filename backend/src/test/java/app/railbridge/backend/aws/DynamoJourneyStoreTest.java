package app.railbridge.backend.aws;

import app.railbridge.backend.core.ConcurrentUpdateException;
import app.railbridge.backend.core.Country;
import app.railbridge.backend.core.HistoryEvent;
import app.railbridge.backend.core.JourneyRecord;
import app.railbridge.backend.core.TravellerType;
import app.railbridge.backend.core.JourneyStatus;
import app.railbridge.backend.core.LastCheck;
import app.railbridge.backend.core.TripPlan;
import app.railbridge.engine.TrackerState;
import app.railbridge.engine.model.Journey;
import app.railbridge.engine.model.RiskState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemResponse;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DynamoJourneyStoreTest {

    static final LocalDate DAY = LocalDate.of(2026, 12, 17);
    static final TripPlan PLAN = new TripPlan("R 9671", "U 8573", Instant.parse("2026-12-17T16:10:00Z"),
            Instant.parse("2026-12-17T16:27:00Z"), Instant.parse("2026-12-17T16:38:00Z"),
            Instant.parse("2026-12-17T16:46:00Z"));

    static JourneyRecord sample(LastCheck last, long version) {
        Journey j = new Journey("id-1", "KE", 9671, DAY, "PSL", 8573, DAY.plusDays(1), "LPV", Duration.ofMinutes(2))
                .withChangeTime(Duration.ofMinutes(10));
        return new JourneyRecord("id-1", Country.IN, j, PLAN, TravellerType.LUGGAGE, JourneyStatus.ACTIVE,
                new TrackerState(RiskState.AT_RISK, RiskState.SAFE, 1),
                Instant.parse("2026-12-17T16:00:00Z"), Instant.parse("2026-12-17T16:05:00Z"),
                Instant.parse("2026-12-17T19:38:00Z"), last, version,
                last == null ? List.of() : List.of(new HistoryEvent(Instant.parse("2026-12-17T16:14:00Z"), RiskState.SAFE, 90, 8,
                        Instant.parse("2026-12-17T16:27:00Z")), new HistoryEvent(Instant.parse("2026-12-17T16:15:00Z"),
                        RiskState.AT_RISK, null, -2, Instant.parse("2026-12-17T16:31:00Z"))));
    }

    @Test
    @DisplayName("Every field survives a round trip through a DynamoDB item")
    void roundTrip() {
        LastCheck last = new LastCheck(Instant.parse("2026-12-17T16:15:00Z"), RiskState.AT_RISK, RiskState.SAFE,
                -2, Instant.parse("2026-12-17T16:31:00Z"), "LIVE_ESTIMATE", "7",
                Instant.parse("2026-12-17T16:38:00Z"), "3", true, 3, 5,
                List.of(new LastCheck.NextTrain("E 8577", Instant.parse("2026-12-17T16:48:00Z"), "4",
                                Instant.parse("2026-12-17T16:56:00Z")),
                        new LastCheck.NextTrain("U 8579", Instant.parse("2026-12-17T16:58:00Z"), null, null)),
                38, "-14°C, heavy snow", 2, null);
        for (JourneyRecord r : new JourneyRecord[]{sample(last, 4), sample(null, 4)}) {
            Map<String, AttributeValue> item = JourneyItemMapper.toItem(r, 4);
            assertEquals(r, JourneyItemMapper.fromItem(item));
        }
        Map<String, AttributeValue> item = JourneyItemMapper.toItem(sample(null, 1), 1);
        assertEquals(Long.toString(Instant.parse("2026-12-19T19:38:00Z").getEpochSecond()), item.get("expiresAt").n(),
                "TTL: two days after monitoring ends");
    }

    @Test
    @DisplayName("Items saved before this version (single alternative, VERY_TIGHT) still load")
    void readsOldItems() {
        LastCheck last = new LastCheck(Instant.parse("2026-12-17T16:15:00Z"), RiskState.AT_RISK, RiskState.AT_RISK,
                2, null, null, null, null, null, false, 3, 5, List.of(), null, null, 0, null);
        Map<String, AttributeValue> item = new java.util.HashMap<>(JourneyItemMapper.toItem(sample(last, 1), 1));
        Map<String, AttributeValue> check = new java.util.HashMap<>(item.get("lastCheck").m());
        check.put("state", AttributeValue.fromS("VERY_TIGHT"));
        check.put("alternative", AttributeValue.fromS("E 8577"));
        check.put("alternativeDeparture", AttributeValue.fromS("2026-12-17T16:48:00Z"));
        item.put("lastCheck", AttributeValue.fromM(check));

        LastCheck read = JourneyItemMapper.fromItem(item).lastCheck();

        assertEquals(RiskState.UNREACHABLE, read.state());
        assertEquals("E 8577", read.alternative());
        assertEquals(Instant.parse("2026-12-17T16:48:00Z"), read.alternativeDeparture());
    }

    @Test
    @DisplayName("Initial state (nothing confirmed yet) round-trips too")
    void initialTracker() {
        Journey j = new Journey("id-2", "KE", 9671, DAY, "PSL", 8573, DAY, "LPV");
        JourneyRecord r = new JourneyRecord("id-2", Country.FI, j, PLAN, TravellerType.LIGHT, JourneyStatus.ACTIVE,
                TrackerState.initial(), Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, null, 0);
        assertEquals(r, JourneyItemMapper.fromItem(JourneyItemMapper.toItem(r, 0)));
    }

    @Test
    @DisplayName("Saves are conditional on the version: create-only first, then 'version = expected'")
    void optimisticLocking() {
        Map<String, Map<String, AttributeValue>> table = new HashMap<>();
        RecordingClient rec = new RecordingClient();
        DynamoDbClient dynamo = rec.create(DynamoDbClient.class, req -> {
            if (req instanceof GetItemRequest g) {
                return GetItemResponse.builder().item(table.get(g.key().get("id").s())).build();
            }
            PutItemRequest p = (PutItemRequest) req;
            Map<String, AttributeValue> current = table.get(p.item().get("id").s());
            boolean ok = current == null
                    ? p.conditionExpression().equals("attribute_not_exists(id)")
                    : current.get("version").n().equals(p.expressionAttributeValues().get(":expected").n());
            if (!ok) throw ConditionalCheckFailedException.builder().message("no").build();
            table.put(p.item().get("id").s(), p.item());
            return PutItemResponse.builder().build();
        });
        DynamoJourneyStore store = new DynamoJourneyStore(dynamo, "Journeys");

        JourneyRecord v1 = store.save(sample(null, 0));
        assertEquals(1, v1.version());
        assertEquals("Journeys", rec.last(PutItemRequest.class).tableName());
        assertEquals(v1, store.find("id-1").orElseThrow());
        assertTrue(rec.last(GetItemRequest.class).consistentRead());

        JourneyRecord v2 = store.save(v1.withStatus(JourneyStatus.FINISHED));
        assertEquals(2, v2.version());
        assertThrows(ConcurrentUpdateException.class, () -> store.save(v1.withStatus(JourneyStatus.STOPPED)),
                "a writer holding the old version loses");
        assertEquals(JourneyStatus.FINISHED, store.find("id-1").orElseThrow().status());
        assertTrue(store.find("other").isEmpty());
    }
}
