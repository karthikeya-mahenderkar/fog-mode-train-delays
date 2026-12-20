package app.railbridge.engine.policy;

import java.time.Duration;

/**
 * @param atRiskBelow            slack below this is AT_RISK (slack below zero is MISSED)
 * @param safeRecoveryAt         to go back to SAFE, slack must reach this (higher than
 *                               {@code atRiskBelow}: the gap between the two is the hysteresis band)
 * @param checksToConfirmImprovement consecutive checks an improvement must hold before we believe it
 */
public record RiskThresholds(Duration atRiskBelow, Duration safeRecoveryAt, int checksToConfirmImprovement) {

    public RiskThresholds {
        if (safeRecoveryAt.compareTo(atRiskBelow) < 0) {
            throw new IllegalArgumentException("safeRecoveryAt must be >= atRiskBelow");
        }
        if (checksToConfirmImprovement < 1) {
            throw new IllegalArgumentException("checksToConfirmImprovement must be >= 1");
        }
    }

    public static RiskThresholds defaults() {
        return new RiskThresholds(Duration.ofMinutes(3), Duration.ofMinutes(5), 2);
    }
}
