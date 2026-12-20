package fi.fogmode.engine;

import fi.fogmode.engine.model.EstimateQuality;
import fi.fogmode.engine.model.Journey;
import fi.fogmode.engine.model.RiskState;
import fi.fogmode.engine.model.Segment;
import fi.fogmode.engine.model.StopTime;
import fi.fogmode.engine.model.TrainStatus;
import fi.fogmode.engine.policy.RiskThresholds;
import fi.fogmode.engine.policy.StalenessPolicy;
import fi.fogmode.engine.policy.TransferTimePolicy;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Stateless: given two train snapshots and "now", how safe is the connection right now?
 *
 * <p>Three deliberate rules:
 * <ol>
 *   <li>Never say "missed" while there is still a chance. Less than the <i>planned</i> change time
 *       (e.g. 5 min with a platform change) is AT_RISK; less than the <i>minimum</i> (about 3 min)
 *       is VERY_TIGHT. MISSED only once the connecting train has <b>actually left</b> (or a train is
 *       cancelled), and even then not if the passenger arrived with enough time to make it.</li>
 *   <li>Stale or missing data can push SAFE down to AT_RISK, but never further on its own:
 *       VERY_TIGHT is judged on the best estimate without the staleness margin.</li>
 *   <li>For leg 2 we only rely on a delay when it is fresh. A stale "leg 2 is late" could already
 *       be outdated, and a train can make up lost time but cannot leave early, so the timetable is
 *       the safe assumption.</li>
 * </ol>
 */
public final class RiskEvaluator {

    private final TransferTimePolicy transferPolicy;
    private final StalenessPolicy stalenessPolicy;
    private final RiskThresholds thresholds;

    public RiskEvaluator(TransferTimePolicy transferPolicy, StalenessPolicy stalenessPolicy,
                         RiskThresholds thresholds) {
        this.transferPolicy = transferPolicy;
        this.stalenessPolicy = stalenessPolicy;
        this.thresholds = thresholds;
    }

    public static RiskEvaluator withDefaults() {
        return new RiskEvaluator(TransferTimePolicy.defaults(), StalenessPolicy.defaults(), RiskThresholds.defaults());
    }

    public Assessment evaluate(Journey journey, TrainStatus leg1, TrainStatus leg2, Instant now) {
        StopTime arrival = segment(leg1, journey.origin(), journey.transfer()).arrival();
        StopTime departure = segment(leg2, journey.transfer(), journey.destination()).departure();
        List<String> notes = new ArrayList<>();

        // Leg 1: when do we reach the transfer station, and how much do we trust that?
        Instant eta = arrival.best();
        EstimateQuality quality = arrival.quality();
        Duration leg1Age = leg1.dataAge(now);
        Duration margin = stalenessPolicy.marginFor(quality, leg1Age);
        if (quality == EstimateQuality.SCHEDULE_ONLY) {
            notes.add("No live estimate for " + leg1.label() + " at " + journey.transfer()
                    + "; using the timetable with a safety margin");
        } else if (quality == EstimateQuality.LIVE_ESTIMATE && stalenessPolicy.isVeryStale(leg1Age)) {
            notes.add(leg1.label() + " has not reported for " + leg1Age.toMinutes() + " min");
        }

        // Leg 2: when does the connecting train leave?
        Instant leg2Departure = effectiveDeparture(departure, leg2, now, notes);

        // The passenger's own extra time (slow pace, luggage) raises both the minimum and the plan.
        Duration extra = journey.extraChangeTime();
        Duration transfer = transferPolicy.transferTime(journey.transfer(), arrival.track(), departure.track()).plus(extra);
        Duration minimum = transferPolicy.minimumTime(journey.transfer()).plus(extra);

        Duration timeToChange = Duration.between(eta, leg2Departure);
        Duration slackBeforeMargin = timeToChange.minus(transfer);
        Duration slack = slackBeforeMargin.minus(margin);

        RiskState state = classify(leg1, leg2, arrival, departure, timeToChange, minimum, slack, notes);
        return new Assessment(state, slack, slackBeforeMargin, timeToChange, eta, quality, arrival.track(),
                leg2Departure, departure.track(), departure.actual() != null,
                transfer, minimum, extra, margin, leg1Age, notes);
    }

    private Instant effectiveDeparture(StopTime departure, TrainStatus leg2, Instant now, List<String> notes) {
        if (departure.actual() != null) {
            return departure.actual(); // it has already left
        }
        if (departure.liveEstimate() != null && departure.liveEstimate().isAfter(departure.scheduled())) {
            if (stalenessPolicy.isFresh(leg2.dataAge(now))) {
                return departure.liveEstimate();
            }
            notes.add(leg2.label() + " was reported late, but that report is old; assuming it leaves on time");
        }
        return departure.scheduled(); // never earlier than the timetable
    }

    private RiskState classify(TrainStatus leg1, TrainStatus leg2, StopTime arrival, StopTime departure,
                               Duration timeToChange, Duration minimum, Duration slack, List<String> notes) {
        if (leg1.cancelled() || arrival.cancelled()) {
            notes.add(leg1.label() + " is cancelled");
            return RiskState.MISSED;
        }
        if (leg2.cancelled() || departure.cancelled()) {
            notes.add(leg2.label() + " is cancelled");
            return RiskState.MISSED;
        }
        boolean enoughToChange = timeToChange.compareTo(minimum) >= 0;
        if (departure.actual() != null) {
            // Leg 2 has left. If leg 1 really arrived in time, assume the passenger made it.
            boolean madeIt = arrival.actual() != null && enoughToChange;
            return madeIt ? RiskState.SAFE : RiskState.MISSED;
        }
        if (!enoughToChange) {
            return RiskState.VERY_TIGHT; // less than the bare minimum, but the train is still there
        }
        if (slack.compareTo(thresholds.atRiskBelow()) < 0) {
            return RiskState.AT_RISK;
        }
        return RiskState.SAFE;
    }

    private static Segment segment(TrainStatus train, String from, String to) {
        return train.segment(from, to).orElseThrow(() -> new IllegalArgumentException(
                train.label() + " does not carry passengers from " + from + " to " + to));
    }
}
