package app.railbridge.engine;

import app.railbridge.engine.model.EstimateQuality;
import app.railbridge.engine.model.RiskState;
import app.railbridge.engine.model.WeatherCaution;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * The result of one evaluation, before hysteresis. Keeps every input to the decision so an
 * alert (or an interviewer) can see exactly why a state was chosen.
 *
 * <pre>
 * timeToChange      = leg2Departure - leg1Eta                 (what the passenger will have)
 * slackBeforeMargin = timeToChange - transferTime             (vs. the recommended change time)
 * slack             = slackBeforeMargin - stalenessMargin     (extra caution for old data)
 * </pre>
 *
 * @param state           raw state for this check only; {@link HysteresisFilter} decides whether it sticks
 * @param transferTime    recommended change time (minimum + platform allowance)
 * @param minimumTransfer least realistic change time; below this (while leg 2 has not left) the state is UNREACHABLE
 * @param leg2Departed    true once the connecting train has actually left the transfer station
 * @param personalExtra   the passenger's own extra time, already included in both change times above
 * @param weather         the weather at the transfer station; its extra time is already in transferTime
 * @param chance          estimated probability (0–1) of making the connection, see {@link ConnectionChance}
 */
public record Assessment(
        RiskState state,
        Duration slack,
        Duration slackBeforeMargin,
        Duration timeToChange,
        Instant leg1Eta,
        EstimateQuality leg1EtaQuality,
        String leg1Track,
        Instant leg2Departure,
        String leg2Track,
        boolean leg2Departed,
        Duration transferTime,
        Duration minimumTransfer,
        Duration personalExtra,
        Duration stalenessMargin,
        Duration leg1DataAge,
        List<String> notes,
        WeatherCaution weather,
        double chance) {

    public Assessment {
        notes = List.copyOf(notes);
    }

    /** Extra time allowed on top of the minimum because of the platform change (or unknown platform). */
    public Duration platformAllowance() {
        return transferTime.minus(minimumTransfer);
    }
}
