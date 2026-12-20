package app.railbridge.backend.core;

import app.railbridge.data.digitraffic.DigitrafficException;
import app.railbridge.engine.Assessment;
import app.railbridge.engine.CheckResult;
import app.railbridge.engine.DataUnavailableException;
import app.railbridge.engine.JourneyMonitor;
import app.railbridge.engine.TrackerState;
import app.railbridge.engine.model.RiskState;
import app.railbridge.engine.model.WeatherCaution;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

/**
 * One scheduled tick for one journey: load → (skip if not due) → weather → check → save → maybe stop.
 *
 * <p>All the train logic is in the engine's {@link JourneyMonitor}; this class only handles the
 * journey's lifecycle around it. The result is saved for the status page to show.
 */
public final class CheckService {

    public enum Outcome {
        /** Checked and saved. */
        CHECKED,
        /** Not due yet (India saves its API quota; see {@link CheckCadence}). Nothing called or saved. */
        SKIPPED,
        /** The train data source had nothing usable; the previous state was kept. */
        DATA_UNAVAILABLE,
        /** Nothing left to watch: leg 2 left, a train was cancelled or the window ended. Schedule removed. */
        FINISHED,
        /** The journey was stopped or no longer exists. Schedule removed. */
        NOT_ACTIVE,
        /** Someone else saved the journey meanwhile; the next tick will try again. */
        CONFLICT
    }

    /** What happened, for the log. */
    public record Report(String journeyId, Outcome outcome, RiskState state) {
    }

    private final JourneyStore store;
    private final CheckScheduler scheduler;
    private final Railways railways;
    private final WeatherService weather;
    private final Clock clock;

    public CheckService(JourneyStore store, CheckScheduler scheduler, Railways railways, WeatherService weather,
                        Clock clock) {
        this.store = store;
        this.scheduler = scheduler;
        this.railways = railways;
        this.weather = weather;
        this.clock = clock;
    }

    public Report run(String journeyId) {
        Optional<JourneyRecord> found = store.find(journeyId);
        if (found.isEmpty() || found.get().status() != JourneyStatus.ACTIVE) {
            scheduler.cancel(journeyId);
            return new Report(journeyId, Outcome.NOT_ACTIVE, null);
        }
        JourneyRecord record = found.get();
        Instant now = clock.instant();

        if (now.isAfter(record.monitorUntil())) {
            return finish(record.withCheck(record.tracker(), LastCheck.failed(record.lastCheck(),
                    record.tracker().confirmed(), now, "Monitoring window ended.")));
        }

        LastCheck last = record.lastCheck();
        Instant eta = last != null && last.leg1Eta() != null ? last.leg1Eta() : record.plan().leg1Arrival();
        if (!CheckCadence.due(record.country(), last == null ? null : last.checkedAt(), eta, now)) {
            return new Report(record.id(), Outcome.SKIPPED, record.tracker().confirmed());
        }

        Railway railway = railways.get(record.country());
        CheckResult result;
        try {
            WeatherCaution w = weather.at(record.country(), railway.station(record.journey().transfer()).orElse(null));
            result = railway.monitor().check(record.journey(), record.tracker(), w);
        } catch (DataUnavailableException | DigitrafficException e) {
            // Never guess: keep what we last knew and try again next minute.
            LastCheck note = LastCheck.failed(record.lastCheck(), record.tracker().confirmed(), now,
                    "No fresh train data (" + e.getMessage() + "); kept the previous state.");
            return save(record.withCheck(record.tracker(), note), Outcome.DATA_UNAVAILABLE);
        }

        Assessment a = result.assessment();
        boolean finished = a.leg2Departed() || a.state() == RiskState.MISSED;
        LastCheck summary = summary(result);
        JourneyRecord updated = record.withCheck(result.tracker(), summary).withHistoryFrom(summary);
        return finished ? finish(updated) : save(updated, Outcome.CHECKED);
    }

    /**
     * "What would it look like?" before the passenger starts watching: the same check, nothing saved.
     * For India the trains were just fetched to validate the trip, so the cache answers it.
     */
    public LastCheck preview(Country country, app.railbridge.engine.model.Journey journey) {
        Railway railway = railways.get(country);
        WeatherCaution w = weather.at(country, railway.station(journey.transfer()).orElse(null));
        return summary(railway.monitor().check(journey, TrackerState.initial(), w));
    }

    private Report finish(JourneyRecord record) {
        Report r = save(record.withStatus(JourneyStatus.FINISHED), Outcome.FINISHED);
        if (r.outcome() != Outcome.CONFLICT) {
            scheduler.cancel(record.id());
        }
        return r;
    }

    private Report save(JourneyRecord record, Outcome outcome) {
        try {
            store.save(record);
        } catch (ConcurrentUpdateException e) {
            return new Report(record.id(), Outcome.CONFLICT, record.tracker().confirmed());
        }
        return new Report(record.id(), outcome, record.tracker().confirmed());
    }

    private static LastCheck summary(CheckResult r) {
        Assessment a = r.assessment();
        return new LastCheck(r.checkedAt(), r.tracker().confirmed(), a.state(), minutes(a.timeToChange()),
                a.leg1Eta(), a.leg1EtaQuality().name(), a.leg1Track(),
                a.leg2Departure(), a.leg2Track(), a.leg2Departed(),
                minutes(a.minimumTransfer()), minutes(a.transferTime()),
                r.alternatives().stream().map(s -> new LastCheck.NextTrain(s.train().label(),
                        s.departure().best(), s.departure().track(), s.arrival().best(),
                        s.train().number(), s.train().departureDate().toString())).toList(),
                (int) Math.round(a.chance() * 100), a.weather().summary(), minutes(a.weather().extra()),
                null);
    }

    private static long minutes(java.time.Duration d) {
        return Math.floorDiv(d.toSeconds(), 60);
    }
}
