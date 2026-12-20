package app.railbridge.backend.core;

import app.railbridge.engine.TrackerState;
import app.railbridge.engine.TrainDataSource;
import app.railbridge.engine.model.Journey;
import app.railbridge.engine.model.Segment;
import app.railbridge.engine.model.TrainStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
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

    /** Finland: start checking a little before leg 1 leaves. */
    static final Duration START_BEFORE_DEPARTURE = Duration.ofMinutes(15);
    /** Safety stop: leg 2 normally reports leaving long before this. */
    static final Duration STOP_AFTER_LEG2 = Duration.ofHours(3);
    static final int MAX_EXTRA_MINUTES = 30;

    private static final Pattern STATION = Pattern.compile("^\\p{Lu}{1,6}$");
    private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

    private final Railways railways;
    private final JourneyStore store;
    private final CheckScheduler scheduler;
    private final Clock clock;
    private final Supplier<String> ids;

    public JourneyService(Railways railways, JourneyStore store, CheckScheduler scheduler, Clock clock) {
        this(railways, store, scheduler, clock, () -> UUID.randomUUID().toString());
    }

    JourneyService(Railways railways, JourneyStore store, CheckScheduler scheduler, Clock clock,
                   Supplier<String> ids) {
        this.railways = railways;
        this.store = store;
        this.scheduler = scheduler;
        this.clock = clock;
        this.ids = ids;
    }

    /** A trip that passed all checks against live data, not saved yet. */
    public record Prepared(String id, Country country, Journey journey, TripPlan plan, TravellerType traveller,
                           Instant monitorFrom, Instant monitorUntil) {
    }

    /** Checks the trip against live data and saves it; checks are scheduled from {@code monitorFrom}. */
    public JourneyRecord register(RegistrationRequest req) {
        Prepared p = prepare(req, ids.get());
        // Save first, so the first scheduled check finds the journey. Then schedule.
        JourneyRecord saved = store.save(new JourneyRecord(p.id(), p.country(), p.journey(), p.plan(), p.traveller(),
                JourneyStatus.ACTIVE, TrackerState.initial(), clock.instant(), p.monitorFrom(), p.monitorUntil(), null, 0));
        scheduler.schedule(p.id(), p.monitorFrom(), p.monitorUntil());
        return saved;
    }

    /** Everything {@link #register} checks, without saving: used for the estimate before "Start watching". */
    public Prepared prepare(RegistrationRequest req, String id) {
        Instant now = clock.instant();
        Country country = Country.of(req.country());
        TrainDataSource trains = railways.get(country).trains();
        String origin = station("origin", req.origin());
        String transfer = station("transfer", req.transfer());
        String destination = station("destination", req.destination());
        if (origin.equals(transfer) || transfer.equals(destination) || origin.equals(destination)) {
            throw new InvalidRequestException("origin, transfer and destination must be three different stations");
        }
        int leg1Number = trainNumber("leg1Train", req.leg1Train());
        int leg2Number = trainNumber("leg2Train", req.leg2Train());
        LocalDate date = date(req.date(), now, country);
        TravellerType traveller = TravellerType.of(req.travellerType());

        Segment leg1 = ride(trains, leg1Number, date, origin, transfer);
        Segment leg2 = connectingRide(trains, country, leg2Number, req.leg2Date(), date, transfer, destination, leg1);

        if (leg2.departure().actual() != null) {
            throw new InvalidRequestException(leg2.train().label() + " has already left " + transfer + ".");
        }
        Instant until = leg2.departure().scheduled().plus(STOP_AFTER_LEG2);
        Instant from = country.checkEveryMinute()
                ? later(now, leg1.departure().scheduled().minus(START_BEFORE_DEPARTURE))
                : later(now, leg1.arrival().scheduled().minus(CheckCadence.FAR)); // India: save calls

        Journey journey = changeTime(new Journey(id, origin, leg1Number, leg1.train().departureDate(), transfer,
                leg2Number, leg2.train().departureDate(), destination), req, country, traveller);

        TripPlan plan = new TripPlan(leg1.train().label(), leg2.train().label(),
                leg1.departure().scheduled(), leg1.arrival().scheduled(),
                leg2.departure().scheduled(), leg2.arrival().scheduled());
        return new Prepared(id, country, journey, plan, traveller, from, until);
    }

    /**
     * The passenger's change time: their own choice (3–15 min) if given; otherwise the country's
     * suggestion plus the traveller type's extra (India); otherwise the station's own minimum plus
     * any extra minutes (Finland, the older form).
     */
    static Journey changeTime(Journey j, RegistrationRequest req, Country country, TravellerType traveller) {
        if (req.changeMinutes() != null) {
            int m = req.changeMinutes();
            if (m < Country.MIN_CHANGE_MINUTES || m > Country.MAX_CHANGE_MINUTES) {
                throw new InvalidRequestException("changeMinutes must be between " + Country.MIN_CHANGE_MINUTES
                        + " and " + Country.MAX_CHANGE_MINUTES + ".");
            }
            return j.withChangeTime(Duration.ofMinutes(m));
        }
        if (country.defaultChangeMinutes() != null) {
            int m = Math.min(Country.MAX_CHANGE_MINUTES, country.defaultChangeMinutes() + traveller.extraMinutes());
            return j.withChangeTime(Duration.ofMinutes(m));
        }
        return j.withExtraChangeTime(Duration.ofMinutes(extraMinutes(req.extraChangeMinutes()) + traveller.extraMinutes()));
    }

    public Optional<JourneyRecord> find(String id) {
        return store.find(id);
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

    private static Segment ride(TrainDataSource trains, int number, LocalDate date, String from, String to) {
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
     * after midnight: the train is filed under the next date).
     */
    private static Segment connectingRide(TrainDataSource trains, Country country, int number, LocalDate given,
                                          LocalDate date, String from, String to, Segment leg1) {
        Instant arrival = leg1.arrival().scheduled();
        if (given != null) {
            return checkConnection(ride(trains, number, given, from, to), leg1, country);
        }
        Segment sameDay = tryRide(trains, number, date, from, to);
        if (sameDay != null && !sameDay.departure().scheduled().isBefore(arrival)) {
            return checkConnection(sameDay, leg1, country);
        }
        Segment nextDay = tryRide(trains, number, date.plusDays(1), from, to);
        if (nextDay != null && !nextDay.departure().scheduled().isBefore(arrival)) {
            return checkConnection(nextDay, leg1, country);
        }
        if (sameDay == null && nextDay == null) {
            return ride(trains, number, date, from, to); // throws the clearest error
        }
        return checkConnection(sameDay != null ? sameDay : nextDay, leg1, country);
    }

    private static Segment tryRide(TrainDataSource trains, int number, LocalDate date, String from, String to) {
        try {
            return ride(trains, number, date, from, to);
        } catch (InvalidRequestException e) {
            return null;
        }
    }

    private static Segment checkConnection(Segment leg2, Segment leg1, Country country) {
        Instant arrival = leg1.arrival().scheduled();
        Instant departure = leg2.departure().scheduled();
        ZoneId zone = country.zone();
        if (departure.isBefore(arrival)) {
            throw new InvalidRequestException(leg2.train().label() + " leaves " + leg1.arrival().station()
                    + " at " + HH_MM.format(departure.atZone(zone)) + ", before " + leg1.train().label()
                    + " arrives (" + HH_MM.format(arrival.atZone(zone)) + "). Check the trains and the date.");
        }
        if (Duration.between(arrival, departure).compareTo(country.maxConnection()) > 0) {
            throw new InvalidRequestException("The two trains are more than " + country.maxConnection().toHours()
                    + " hours apart: that's not a connection we can watch. Check the trains and the date.");
        }
        return leg2;
    }

    // ---- input checks ----

    private static String station(String field, String raw) {
        String s = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (!STATION.matcher(s).matches()) {
            throw new InvalidRequestException(field + " must be a station code such as PSL (Pasila) or SC (Secunderabad).");
        }
        return s;
    }

    private static int trainNumber(String field, Integer n) {
        if (n == null || n < 1 || n > 99_999) {
            throw new InvalidRequestException(field + " must be a train number such as 8573 or 12723.");
        }
        return n;
    }

    /** Leg 1's date (the day it started, local time). Indian trains can have started days earlier. */
    private static LocalDate date(LocalDate d, Instant now, Country country) {
        LocalDate today = now.atZone(country.zone()).toLocalDate();
        if (d == null) {
            return today;
        }
        if (d.isBefore(today.minusDays(country.daysBack())) || d.isAfter(today.plusDays(2))) {
            String from = country.daysBack() == 1 ? "yesterday" : country.daysBack() + " days ago";
            throw new InvalidRequestException("date must be between " + from + " and 2 days ahead ("
                    + country.displayName() + " time).");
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
