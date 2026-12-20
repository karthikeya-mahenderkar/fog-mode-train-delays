package fi.fogmode.backend.core;

import fi.fogmode.engine.TrackerState;
import fi.fogmode.engine.TrainDataSource;
import fi.fogmode.engine.model.Journey;
import fi.fogmode.engine.model.Segment;
import fi.fogmode.engine.model.TrainStatus;
import fi.fogmode.engine.time.TimeDisplay;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Registering, looking up and stopping journeys (the HTTP API's logic, with no HTTP in it).
 *
 * <p>Registration checks the trip against real data before accepting it, so a typo becomes a
 * clear error now rather than a silent failure during the trip.
 */
public final class JourneyService {

    /** Start checking a little before leg 1 leaves, so the first alert is ready in time. */
    static final Duration START_BEFORE_DEPARTURE = Duration.ofMinutes(15);
    /** Safety stop: leg 2 normally reports leaving long before this. */
    static final Duration STOP_AFTER_LEG2 = Duration.ofHours(3);
    /** Longer than this between trains is not a connection we can help with. */
    static final Duration MAX_CONNECTION = Duration.ofHours(3);
    static final int MAX_EXTRA_MINUTES = 30;

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern STATION = Pattern.compile("^\\p{Lu}{1,6}$");

    private final TrainDataSource trains;
    private final JourneyStore store;
    private final Notifier notifier;
    private final CheckScheduler scheduler;
    private final Clock clock;
    private final Supplier<String> ids;

    public JourneyService(TrainDataSource trains, JourneyStore store, Notifier notifier,
                          CheckScheduler scheduler, Clock clock) {
        this(trains, store, notifier, scheduler, clock, () -> UUID.randomUUID().toString());
    }

    JourneyService(TrainDataSource trains, JourneyStore store, Notifier notifier,
                   CheckScheduler scheduler, Clock clock, Supplier<String> ids) {
        this.trains = trains;
        this.store = store;
        this.notifier = notifier;
        this.scheduler = scheduler;
        this.clock = clock;
        this.ids = ids;
    }

    public JourneyRecord register(RegistrationRequest req) {
        Instant now = clock.instant();
        String email = email(req.email());
        String origin = station("origin", req.origin());
        String transfer = station("transfer", req.transfer());
        String destination = station("destination", req.destination());
        if (origin.equals(transfer) || transfer.equals(destination) || origin.equals(destination)) {
            throw new InvalidRequestException("origin, transfer and destination must be three different stations");
        }
        int leg1Number = trainNumber("leg1Train", req.leg1Train());
        int leg2Number = trainNumber("leg2Train", req.leg2Train());
        LocalDate date = date(req.date(), now);
        int extra = extraMinutes(req.extraChangeMinutes());

        Segment leg1 = ride(leg1Number, date, origin, transfer);
        Segment leg2 = connectingRide(leg2Number, req.leg2Date(), date, transfer, destination, leg1);

        if (leg2.departure().actual() != null) {
            throw new InvalidRequestException(leg2.train().label() + " has already left " + transfer + ".");
        }
        Instant from = later(now, leg1.departure().scheduled().minus(START_BEFORE_DEPARTURE));
        Instant until = leg2.departure().scheduled().plus(STOP_AFTER_LEG2);

        String id = ids.get();
        Journey journey = new Journey(id, origin, leg1Number, leg1.train().departureDate(), transfer,
                leg2Number, leg2.train().departureDate(), destination, Duration.ofMinutes(extra));

        // Subscribe first: if email fails we have saved nothing. Then save, so the first scheduled
        // check finds the journey. Then schedule.
        TripPlan plan = new TripPlan(leg1.train().label(), leg2.train().label(),
                leg1.departure().scheduled(), leg1.arrival().scheduled(),
                leg2.departure().scheduled(), leg2.arrival().scheduled());
        String subscription = notifier.subscribe(email);
        JourneyRecord saved = store.save(new JourneyRecord(id, email, journey, plan, JourneyStatus.ACTIVE,
                TrackerState.initial(), subscription, false, now, from, until, null, 0));
        scheduler.schedule(id, from, until);
        return saved;
    }

    /** The journey, with a fresh look at whether the email has been confirmed yet. */
    public Optional<JourneyRecord> find(String id) {
        return store.find(id).map(r -> {
            if (r.emailConfirmed() || !notifier.isConfirmed(r.subscriptionArn())) {
                return r;
            }
            try {
                return store.save(r.withEmailConfirmed(true));
            } catch (ConcurrentUpdateException e) {
                return r.withEmailConfirmed(true); // a check saved meanwhile; it will cache it too
            }
        });
    }

    /** Stops checking. Returns empty if there is no such journey. */
    public Optional<JourneyRecord> stop(String id) {
        Optional<JourneyRecord> found = store.find(id);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        scheduler.cancel(id); // first, so no new check starts
        JourneyRecord r = found.get();
        if (r.status() != JourneyStatus.ACTIVE) {
            return found;
        }
        try {
            return Optional.of(store.save(r.withStatus(JourneyStatus.STOPPED)));
        } catch (ConcurrentUpdateException e) {
            // a check finished at the same moment: read again and retry once
            return store.find(id).map(fresh -> fresh.status() == JourneyStatus.ACTIVE
                    ? store.save(fresh.withStatus(JourneyStatus.STOPPED)) : fresh);
        }
    }

    // ---- checking the trip against real data ----

    private Segment ride(int number, LocalDate date, String from, String to) {
        TrainStatus train = trains.train(number, date).orElseThrow(() ->
                new InvalidRequestException("We can't find train " + number + " on " + date + "."));
        Segment segment = train.segment(from, to).orElseThrow(() -> new InvalidRequestException(
                train.label() + " on " + date + " doesn't stop at " + from + " and then " + to + "."));
        if (train.cancelled()) {
            throw new InvalidRequestException(train.label() + " on " + date + " is cancelled.");
        }
        return segment;
    }

    /**
     * Leg 2 on the given date, or else on the trip date, or else the next day (a connection
     * after midnight: Digitraffic files that train under the next date).
     */
    private Segment connectingRide(int number, LocalDate given, LocalDate date, String from, String to,
                                   Segment leg1) {
        Instant arrival = leg1.arrival().scheduled();
        if (given != null) {
            return checkConnection(ride(number, given, from, to), leg1);
        }
        Segment sameDay = tryRide(number, date, from, to);
        if (sameDay != null && !sameDay.departure().scheduled().isBefore(arrival)) {
            return checkConnection(sameDay, leg1);
        }
        Segment nextDay = tryRide(number, date.plusDays(1), from, to);
        if (nextDay != null && !nextDay.departure().scheduled().isBefore(arrival)) {
            return checkConnection(nextDay, leg1);
        }
        if (sameDay == null && nextDay == null) {
            return ride(number, date, from, to); // throws the clearest error
        }
        return checkConnection(sameDay != null ? sameDay : nextDay, leg1);
    }

    private Segment tryRide(int number, LocalDate date, String from, String to) {
        try {
            return ride(number, date, from, to);
        } catch (InvalidRequestException e) {
            return null;
        }
    }

    private static Segment checkConnection(Segment leg2, Segment leg1) {
        Instant arrival = leg1.arrival().scheduled();
        Instant departure = leg2.departure().scheduled();
        if (departure.isBefore(arrival)) {
            throw new InvalidRequestException(leg2.train().label() + " leaves " + leg1.arrival().station()
                    + " at " + TimeDisplay.time(departure) + ", before " + leg1.train().label()
                    + " arrives (" + TimeDisplay.time(arrival) + "). Check the trains and the date.");
        }
        if (Duration.between(arrival, departure).compareTo(MAX_CONNECTION) > 0) {
            throw new InvalidRequestException("The two trains are more than 3 hours apart: that's not a "
                    + "connection we can watch. Check the trains and the date.");
        }
        return leg2;
    }

    // ---- input checks ----

    private static String email(String raw) {
        String e = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (e.length() > 254 || !EMAIL.matcher(e).matches()) {
            throw new InvalidRequestException("Please give a valid email address.");
        }
        return e;
    }

    private static String station(String field, String raw) {
        String s = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!STATION.matcher(s).matches()) {
            throw new InvalidRequestException(field + " must be a station code such as PSL (Pasila).");
        }
        return s;
    }

    private static int trainNumber(String field, Integer n) {
        if (n == null || n < 1 || n > 99_999) {
            throw new InvalidRequestException(field + " must be a train number such as 8573.");
        }
        return n;
    }

    private static LocalDate date(LocalDate d, Instant now) {
        LocalDate today = now.atZone(TimeDisplay.TRAIN_ZONE).toLocalDate();
        if (d == null) {
            return today;
        }
        if (d.isBefore(today.minusDays(1)) || d.isAfter(today.plusDays(2))) {
            throw new InvalidRequestException("date must be between yesterday and 2 days ahead (Finnish time).");
        }
        return d;
    }

    private static int extraMinutes(Integer m) {
        if (m == null) {
            return 0;
        }
        if (m < 0 || m > MAX_EXTRA_MINUTES) {
            throw new InvalidRequestException("extraChangeMinutes must be between 0 and " + MAX_EXTRA_MINUTES + ".");
        }
        return m;
    }

    private static Instant later(Instant a, Instant b) {
        return a.isAfter(b) ? a : b;
    }
}
