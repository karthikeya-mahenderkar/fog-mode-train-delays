package fi.fogmode.backend.core;

import fi.fogmode.data.digitraffic.DigitrafficException;
import fi.fogmode.engine.Alert;
import fi.fogmode.engine.Assessment;
import fi.fogmode.engine.CheckResult;
import fi.fogmode.engine.DataUnavailableException;
import fi.fogmode.engine.JourneyMonitor;
import fi.fogmode.engine.TrackerState;
import fi.fogmode.engine.model.RiskState;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

/**
 * One scheduled tick for one journey: load → check → maybe email → save → maybe stop.
 *
 * <p>All the train logic is in the engine's {@link JourneyMonitor}; this class only handles the
 * journey's lifecycle around it.
 */
public final class CheckService {

    public enum Outcome {
        /** Checked; an alert was sent if the state changed. */
        CHECKED,
        /** Checked, but the email isn't confirmed yet, so nothing was sent and the state was not advanced. */
        HELD_UNCONFIRMED,
        /** Digitraffic had nothing usable; the previous state was kept. */
        DATA_UNAVAILABLE,
        /** Nothing left to watch: leg 2 left, a train was cancelled or the window ended. Schedule removed. */
        FINISHED,
        /** The journey was stopped or no longer exists. Schedule removed. */
        NOT_ACTIVE,
        /** Someone else saved the journey meanwhile; the next tick will try again. */
        CONFLICT
    }

    /** What happened, for the log. Never contains the email address. */
    public record Report(String journeyId, Outcome outcome, RiskState state, String alertSubject) {
    }

    static final String HELD_NOTE =
            "Alerts are on hold until you click the confirmation link in the email from AWS Notifications.";

    private final JourneyStore store;
    private final Notifier notifier;
    private final CheckScheduler scheduler;
    private final JourneyMonitor monitor;
    private final Clock clock;

    public CheckService(JourneyStore store, Notifier notifier, CheckScheduler scheduler,
                        JourneyMonitor monitor, Clock clock) {
        this.store = store;
        this.notifier = notifier;
        this.scheduler = scheduler;
        this.monitor = monitor;
        this.clock = clock;
    }

    public Report run(String journeyId) {
        Optional<JourneyRecord> found = store.find(journeyId);
        if (found.isEmpty() || found.get().status() != JourneyStatus.ACTIVE) {
            scheduler.cancel(journeyId);
            return new Report(journeyId, Outcome.NOT_ACTIVE, null, null);
        }
        JourneyRecord stored = found.get();
        Instant now = clock.instant();

        if (now.isAfter(stored.monitorUntil())) {
            return finish(stored.withCheck(stored.tracker(), LastCheck.failed(stored.lastCheck(),
                    stored.tracker().confirmed(), now, "Monitoring window ended.")), null);
        }

        boolean confirmed = stored.emailConfirmed() || notifier.isConfirmed(stored.subscriptionArn());
        JourneyRecord record = stored.withEmailConfirmed(confirmed);

        CheckResult result;
        try {
            result = monitor.check(record.journey(), record.tracker());
        } catch (DataUnavailableException | DigitrafficException e) {
            // Never guess: keep what we last knew and try again next minute.
            LastCheck note = LastCheck.failed(record.lastCheck(), record.tracker().confirmed(), now,
                    "No fresh train data (" + e.getMessage() + "); kept the previous state.");
            return save(record.withCheck(record.tracker(), note), Outcome.DATA_UNAVAILABLE, null);
        }

        Assessment a = result.assessment();
        String previousSubject = record.lastCheck() == null ? null : record.lastCheck().lastAlertSubject();
        boolean finished = a.leg2Departed() || a.state() == RiskState.MISSED;

        if (!confirmed) {
            // Don't advance the tracker: once the passenger confirms, the first check alerts them
            // about the situation as it is then, instead of a change they never heard about.
            LastCheck held = summary(result, result.tracker().confirmed(), previousSubject, HELD_NOTE);
            JourneyRecord updated = record.withCheck(record.tracker(), held);
            return finished ? finish(updated, null) : save(updated, Outcome.HELD_UNCONFIRMED, null);
        }

        // Send before saving: if the save then fails, the next tick may repeat the email, which
        // is better than an alert that is never sent.
        Optional<Alert> alert = result.alert();
        alert.ifPresent(x -> notifier.send(record.email(), x));
        String subject = alert.map(Alert::subject).orElse(previousSubject);

        JourneyRecord updated = record.withCheck(result.tracker(),
                summary(result, result.tracker().confirmed(), subject, null));
        return finished ? finish(updated, subject(alert))
                : save(updated, Outcome.CHECKED, subject(alert));
    }

    private Report finish(JourneyRecord record, String sentSubject) {
        Report r = save(record.withStatus(JourneyStatus.FINISHED), Outcome.FINISHED, sentSubject);
        if (r.outcome() != Outcome.CONFLICT) {
            scheduler.cancel(record.id());
        }
        return r;
    }

    private Report save(JourneyRecord record, Outcome outcome, String sentSubject) {
        try {
            store.save(record);
        } catch (ConcurrentUpdateException e) {
            return new Report(record.id(), Outcome.CONFLICT, record.tracker().confirmed(), sentSubject);
        }
        return new Report(record.id(), outcome, record.tracker().confirmed(), sentSubject);
    }

    private static LastCheck summary(CheckResult r, RiskState state, String alertSubject, String note) {
        Assessment a = r.assessment();
        return new LastCheck(r.checkedAt(), state, a.state(), minutes(a.timeToChange()),
                a.leg1Eta(), a.leg1EtaQuality().name(), a.leg1Track(),
                a.leg2Departure(), a.leg2Track(), a.leg2Departed(),
                minutes(a.minimumTransfer()), minutes(a.transferTime()),
                r.alternative().map(s -> s.train().label()).orElse(null),
                r.alternative().map(s -> s.departure().best()).orElse(null),
                alertSubject, note);
    }

    private static long minutes(java.time.Duration d) {
        return Math.floorDiv(d.toSeconds(), 60);
    }

    private static String subject(Optional<Alert> alert) {
        return alert.map(Alert::subject).orElse(null);
    }
}
