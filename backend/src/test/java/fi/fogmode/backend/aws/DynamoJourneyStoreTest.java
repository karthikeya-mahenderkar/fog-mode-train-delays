package fi.fogmode.backend.aws;

import fi.fogmode.backend.core.ConcurrentUpdateException;
import fi.fogmode.backend.core.JourneyRecord;
import fi.fogmode.backend.core.JourneyStatus;
import fi.fogmode.backend.core.LastCheck;
import fi.fogmode.backend.core.TripPlan;
import fi.fogmode.engine.TrackerState;
import fi.fogmode.engine.model.Journey;
import fi.fogmode.engine.model.RiskState;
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
        Journey j = new Journey("id-1", "KE", 9671, DAY, "PSL", 8573, DAY.plusDays(1), "LPV", Duration.ofMinutes(2));
        return new JourneyRecord("id-1", "a@b.fi", j, PLAN, JourneyStatus.ACTIVE,
                new TrackerState(RiskState.AT_RISK, RiskState.SAFE, 1), "arn:sub", true,
                Instant.parse("2026-12-17T16:00:00Z"), Instant.parse("2026-12-17T16:05:00Z"),
                Instant.parse("2026-12-17T19:38:00Z"), last, version);
    }

    @Test
    @DisplayName("Every field survives a round trip through a DynamoDB item")
    void roundTrip() {
        LastCheck last = new LastCheck(Instant.parse("2026-12-17T16:15:00Z"), RiskState.AT_RISK, RiskState.SAFE,
                -2, Instant.parse("2026-12-17T16:31:00Z"), "LIVE_ESTIMATE", "7",
                Instant.parse("2026-12-17T16:38:00Z"), "3", true, 3, 5,
                "E 8577", Instant.parse("2026-12-17T16:48:00Z"), "Fog Mode: tight", null);
        for (JourneyRecord r : new JourneyRecord[]{sample(last, 4), sample(null, 4)}) {
            Map<String, AttributeValue> item = JourneyItemMapper.toItem(r, 4);
            assertEquals(r, JourneyItemMapper.fromItem(item));
        }
        Map<String, AttributeValue> item = JourneyItemMapper.toItem(sample(null, 1), 1);
        assertEquals(Long.toString(Instant.parse("2026-12-19T19:38:00Z").getEpochSecond()), item.get("expiresAt").n(),
                "TTL: two days after monitoring ends");
    }

    @Test
    @DisplayName("Initial state (nothing confirmed yet) round-trips too")
    void initialTracker() {
        Journey j = new Journey("id-2", "KE", 9671, DAY, "PSL", 8573, DAY, "LPV");
        JourneyRecord r = new JourneyRecord("id-2", "a@b.fi", j, PLAN, JourneyStatus.ACTIVE,
                TrackerState.initial(), null, false, Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, null, 0);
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
