package fi.fogmode.backend.aws;

import fi.fogmode.backend.core.Notifier;
import fi.fogmode.engine.Alert;
import software.amazon.awssdk.services.sns.SnsClient;
import software.amazon.awssdk.services.sns.model.MessageAttributeValue;
import software.amazon.awssdk.services.sns.model.NotFoundException;

import java.util.Map;

/**
 * Email through one SNS topic. Each address has one subscription with a filter policy
 * {@code {"recipient": ["<email>"]}}, and each alert carries a {@code recipient} attribute, so SNS
 * delivers it to that one person only. One subscription serves all of a passenger's journeys,
 * so they confirm their address once.
 *
 * <p>SNS sends the confirmation email itself when we subscribe; the link expires after 3 days.
 * Until it is clicked, the subscription is "pending" and SNS delivers nothing to it.
 */
public final class SnsNotifier implements Notifier {

    static final String RECIPIENT = "recipient";
    private static final int MAX_SUBJECT = 100;

    private final SnsClient sns;
    private final String topicArn;

    public SnsNotifier(SnsClient sns, String topicArn) {
        this.sns = sns;
        this.topicArn = topicArn;
    }

    @Override
    public String subscribe(String email) {
        return sns.subscribe(b -> b.topicArn(topicArn)
                .protocol("email")
                .endpoint(email)
                .attributes(Map.of("FilterPolicy", filterPolicy(email)))
                .returnSubscriptionArn(true) // an ARN even while pending, so we can ask about it later
        ).subscriptionArn();
    }

    @Override
    public boolean isConfirmed(String subscriptionArn) {
        if (subscriptionArn == null) {
            return false;
        }
        try {
            Map<String, String> attributes = sns.getSubscriptionAttributes(b -> b.subscriptionArn(subscriptionArn))
                    .attributes();
            return "false".equals(attributes.get("PendingConfirmation"));
        } catch (NotFoundException e) {
            return false; // unsubscribed, or the confirmation link expired
        }
    }

    @Override
    public void send(String email, Alert alert) {
        sns.publish(b -> b.topicArn(topicArn)
                .subject(subject(alert.subject()))
                .message(alert.body())
                .messageAttributes(Map.of(RECIPIENT, MessageAttributeValue.builder()
                        .dataType("String").stringValue(email).build())));
    }

    static String filterPolicy(String email) {
        String quoted = email.replace("\\", "\\\\").replace("\"", "\\\"");
        return "{\"" + RECIPIENT + "\":[\"" + quoted + "\"]}";
    }

    /** SNS email subjects: ASCII, one line, under 100 characters. */
    static String subject(String s) {
        String ascii = s.replace('→', '>').replaceAll("[^\\x20-\\x7E]", "?");
        return ascii.length() <= MAX_SUBJECT ? ascii : ascii.substring(0, MAX_SUBJECT - 3) + "...";
    }
}
