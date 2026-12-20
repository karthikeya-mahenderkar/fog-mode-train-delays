package fi.fogmode.backend.core;

import fi.fogmode.engine.Alert;

/** Sends alerts by email (SNS in AWS). */
public interface Notifier {

    /**
     * Starts an email subscription. The provider sends a confirmation link; nothing is delivered
     * until the passenger clicks it. Subscribing the same address again is harmless.
     *
     * @return an id for the subscription, to check later whether it is confirmed
     */
    String subscribe(String email);

    /** True once the passenger has clicked the confirmation link (false if unknown or unsubscribed). */
    boolean isConfirmed(String subscriptionId);

    void send(String email, Alert alert);
}
