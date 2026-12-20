package app.railbridge.engine;

import app.railbridge.engine.model.RiskState;

/** A message to send (by email via SNS in Phase 2). {@code from} is null on the first check. */
public record Alert(RiskState from, RiskState to, String subject, String body) {
}
