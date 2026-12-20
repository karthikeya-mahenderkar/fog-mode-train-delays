package app.railbridge.backend.aws;

import app.railbridge.backend.core.ConcurrentUpdateException;
import app.railbridge.backend.core.JourneyRecord;
import app.railbridge.backend.core.JourneyStore;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;

import java.util.Map;
import java.util.Optional;

/** One item per journey, keyed by {@code id}. Saves use a version number (optimistic locking). */
public final class DynamoJourneyStore implements JourneyStore {

    private final DynamoDbClient dynamo;
    private final String table;

    public DynamoJourneyStore(DynamoDbClient dynamo, String table) {
        this.dynamo = dynamo;
        this.table = table;
    }

    @Override
    public Optional<JourneyRecord> find(String id) {
        GetItemResponse response = dynamo.getItem(b -> b.tableName(table)
                .key(Map.of("id", AttributeValue.fromS(id)))
                .consistentRead(true));
        return response.hasItem() && !response.item().isEmpty()
                ? Optional.of(JourneyItemMapper.fromItem(response.item()))
                : Optional.empty();
    }

    @Override
    public JourneyRecord save(JourneyRecord record) {
        long expected = record.version();
        PutItemRequest.Builder put = PutItemRequest.builder()
                .tableName(table)
                .item(JourneyItemMapper.toItem(record, expected + 1));
        if (expected == 0) {
            put.conditionExpression("attribute_not_exists(id)");
        } else {
            put.conditionExpression("version = :expected")
                    .expressionAttributeValues(Map.of(":expected", AttributeValue.fromN(Long.toString(expected))));
        }
        try {
            dynamo.putItem(put.build());
        } catch (ConditionalCheckFailedException e) {
            throw new ConcurrentUpdateException(record.id());
        }
        return record.withVersion(expected + 1);
    }
}
