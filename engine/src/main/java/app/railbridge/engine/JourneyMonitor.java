package app.railbridge.engine;

import app.railbridge.engine.model.Journey;
import app.railbridge.engine.model.RiskState;
import app.railbridge.engine.model.Segment;
import app.railbridge.engine.model.TrainStatus;
import app.railbridge.engine.model.WeatherCaution;
import app.railbridge.engine.policy.RiskThresholds;
import app.railbridge.engine.policy.StalenessPolicy;
import app.railbridge.engine.policy.TransferTimePolicy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * One monitoring tick: fetch → evaluate → hysteresis → (maybe) alternative → (maybe) alert.
 *
 * <p>The monitor itself keeps no state: the caller passes in the previous {@link TrackerState} and
 * stores the new one. That makes it a natural fit for a stateless Lambda in Phase 2.
 */
public final class JourneyMonitor {

    private static final int ALTERNATIVE_SEARCH_LIMIT = 10;
    /** How many next trains to suggest when the connection is in doubt. */
    static final int ALTERNATIVES_SHOWN = 3;

    private final TrainDataSource source;
    private final RiskEvaluator evaluator;
    private final HysteresisFilter hysteresis;
    private final AlternativeFinder alternatives;
    private final AlertComposer composer;
    private final Clock clock;

    public JourneyMonitor(TrainDataSource source, RiskEvaluator evaluator, HysteresisFilter hysteresis,
                          AlternativeFinder alternatives, AlertComposer composer, Clock clock) {
        this.source = source;
        this.evaluator = evaluator;
        this.hysteresis = hysteresis;
        this.alternatives = alternatives;
        this.composer = composer;
        this.clock = clock;
    }

    public static JourneyMonitor withDefaults(TrainDataSource source, Clock clock) {
        TransferTimePolicy transfer = TransferTimePolicy.defaults();
        RiskThresholds thresholds = RiskThresholds.defaults();
        return new JourneyMonitor(source,
                new RiskEvaluator(transfer, StalenessPolicy.defaults(), thresholds),
                new HysteresisFilter(thresholds),
                new AlternativeFinder(transfer),
                new AlertComposer(),
                clock);
    }

    public CheckResult check(Journey journey, TrackerState previous) {
        return check(journey, previous, WeatherCaution.NONE);
    }

    /** @param weather the weather at the transfer station (its extra walking time goes into the plan) */
    public CheckResult check(Journey journey, TrackerState previous, WeatherCaution weather) {
        Instant now = clock.instant();
        TrainStatus leg1 = fetch(journey.leg1Train(), journey.leg1Date());
        TrainStatus leg2 = fetch(journey.leg2Train(), journey.leg2Date());

        Assessment assessment = evaluator.evaluate(journey, leg1, leg2, now, weather);
        TrackerState next = hysteresis.next(previous, assessment);

        List<Segment> alternative = List.of();
        if (next.confirmed() != RiskState.SAFE) {
            Instant readyAt = assessment.leg1Eta().plus(assessment.stalenessMargin());
            List<TrainStatus> candidates = source.trainsBetween(
                    journey.transfer(), journey.destination(), readyAt, ALTERNATIVE_SEARCH_LIMIT);
            alternative = alternatives.findNext(journey, candidates, readyAt, assessment.leg1Track(), ALTERNATIVES_SHOWN);
        }

        Optional<Alert> alert = Optional.empty();
        if (shouldAlert(previous.confirmed(), next.confirmed())) {
            alert = Optional.of(composer.compose(journey, leg1.label(), leg2.label(),
                    previous.confirmed(), next.confirmed(), assessment, alternative, now));
        }
        return new CheckResult(now, assessment, next, alternative, alert);
    }

    /** Alert only on a change of confirmed state. A first check that is already fine stays quiet. */
    static boolean shouldAlert(RiskState before, RiskState after) {
        if (before == null) {
            return after != RiskState.SAFE;
        }
        return before != after;
    }

    private TrainStatus fetch(int number, LocalDate date) {
        return source.train(number, date).orElseThrow(() ->
                new DataUnavailableException("No data for train " + number + " on " + date));
    }
}
