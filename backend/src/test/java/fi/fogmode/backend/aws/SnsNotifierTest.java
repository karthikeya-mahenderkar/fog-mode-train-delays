package fi.fogmode.backend.aws;

import fi.fogmode.engine.Alert;
import fi.fogmode.engine.model.RiskState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.model.GetSubscriptionAttributesRequest;
import software.amazon.awssdk.services.sns.model.GetSubscriptionAttributesResponse;
import software.amazon.awssdk.services.sns.model.NotFoundException;
import software.amazon.awssdk.services.sns.model.PublishRequest;
import software.amazon.awssdk.services.sns.model.PublishResponse;
import software.amazon.awssdk.services.sns.model.SubscribeRequest;
import software.amazon.awssdk.services.sns.model.SubscribeResponse;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SnsNotifierTest {

    static final String TOPIC = "arn:aws:sns:eu-north-1:123456789012:fog-mode-alerts";

    private final RecordingClient rec = new RecordingClient();
    private final SnsNotifier notifier = new SnsNotifier(rec.create(SnsClient.class, req -> switch (req) {
        case SubscribeRequest s -> SubscribeResponse.builder().subscriptionArn(TOPIC + ":abc").build();
        case GetSubscriptionAttributesRequest g -> {
            if (g.subscriptionArn().endsWith(":gone")) throw NotFoundException.builder().message("gone").build();
            yield GetSubscriptionAttributesResponse.builder()
                    .attributes(Map.of("PendingConfirmation", g.subscriptionArn().endsWith(":abc") ? "false" : "true"))
                    .build();
        }
        case PublishRequest p -> PublishResponse.builder().messageId("m1").build();
        default -> throw new AssertionError(req);
    }), TOPIC);

    @Test
    @DisplayName("Subscribing: email protocol, a filter policy for that one address, ARN even while pending")
    void subscribe() {
        assertEquals(TOPIC + ":abc", notifier.subscribe("a@b.fi"));
        SubscribeRequest s = rec.last(SubscribeRequest.class);
        assertEquals("email", s.protocol());
        assertEquals("a@b.fi", s.endpoint());
        assertEquals("{\"recipient\":[\"a@b.fi\"]}", s.attributes().get("FilterPolicy"));
        assertTrue(s.returnSubscriptionArn());
    }

    @Test
    @DisplayName("Confirmed only when SNS says PendingConfirmation=false; unknown counts as not confirmed")
    void confirmation() {
        assertTrue(notifier.isConfirmed(TOPIC + ":abc"));
        assertFalse(notifier.isConfirmed(TOPIC + ":pending"));
        assertFalse(notifier.isConfirmed(TOPIC + ":gone"));
        assertFalse(notifier.isConfirmed(null));
    }

    @Test
    @DisplayName("Alerts carry the recipient attribute that the filter policy matches")
    void send() {
        notifier.send("a@b.fi", new Alert(null, RiskState.AT_RISK, "Fog Mode: tight connection at PSL", "body"));
        PublishRequest p = rec.last(PublishRequest.class);
        assertEquals(TOPIC, p.topicArn());
        assertEquals("a@b.fi", p.messageAttributes().get("recipient").stringValue());
        assertEquals("String", p.messageAttributes().get("recipient").dataType());
        assertEquals("Fog Mode: tight connection at PSL", p.subject());
        assertEquals("body", p.message());
    }

    @Test
    @DisplayName("Subjects are made SNS-safe: ASCII, under 100 characters")
    void subjects() {
        assertEquals("Leppavaara? 7 > 3", SnsNotifier.subject("Leppavaara\u00e4 7 \u2192 3"));
        String longOne = SnsNotifier.subject("x".repeat(150));
        assertEquals(100, longOne.length());
        assertTrue(longOne.endsWith("..."));
    }
}
