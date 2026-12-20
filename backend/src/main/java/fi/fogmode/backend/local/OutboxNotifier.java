package fi.fogmode.backend.local;

import fi.fogmode.backend.core.Notifier;
import fi.fogmode.engine.Alert;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pretend email for the local server: "sent" emails go to an outbox the page can show, and
 * confirming a subscription is a button instead of a link in an inbox. Subscribing puts the same
 * kind of confirmation email in the outbox that SNS would send.
 */
public final class OutboxNotifier implements Notifier {

    public record Email(Instant sentAt, String to, String subject, String body) {
    }

    private final Clock clock;
    private final Set<String> confirmed = ConcurrentHashMap.newKeySet();
    private final List<Email> outbox = new ArrayList<>();

    public OutboxNotifier(Clock clock) {
        this.clock = clock;
    }

    @Override
    public synchronized String subscribe(String email) {
        if (!confirmed.contains(email)) {
            outbox.add(new Email(clock.instant(), email, "AWS Notification - Subscription Confirmation",
                    "You have chosen to subscribe to the topic \"Fog Mode\".\n"
                    + "To confirm this subscription, click or visit the link below.\n"
                    + "[Confirm subscription]  (local demo: use the button on the page)"));
        }
        return "local:" + email;
    }

    @Override
    public boolean isConfirmed(String subscriptionId) {
        return subscriptionId != null && confirmed.contains(subscriptionId.substring("local:".length()));
    }

    /** What clicking "Confirm subscription" does. */
    public void confirm(String email) {
        confirmed.add(email);
    }

    @Override
    public synchronized void send(String email, Alert alert) {
        if (confirmed.contains(email)) { // SNS also delivers nothing to an unconfirmed address
            outbox.add(new Email(clock.instant(), email, alert.subject(), alert.body()));
        }
    }

    public synchronized List<Email> outbox() {
        return List.copyOf(outbox);
    }
}
