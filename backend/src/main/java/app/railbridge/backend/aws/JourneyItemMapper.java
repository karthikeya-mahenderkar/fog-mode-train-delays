package app.railbridge.backend.aws;

import app.railbridge.backend.core.Country;
import app.railbridge.backend.core.HistoryEvent;
import app.railbridge.backend.core.JourneyRecord;
import app.railbridge.backend.core.TravellerType;
import app.railbridge.backend.core.JourneyStatus;
import app.railbridge.backend.core.LastCheck;
import app.railbridge.backend.core.TripPlan;
import app.railbridge.engine.TrackerState;
import app.railbridge.engine.model.Journey;
import app.railbridge.engine.model.RiskState;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * JourneyRecord ⇄ DynamoDB item, written out by hand: every attribute name is visible here, and
 * there is no reflection to slow down a Lambda cold start.
 *
 * <p>Times are ISO-8601 UTC strings (readable in the console). {@code expiresAt} is epoch seconds
 * for DynamoDB's free TTL clean-up, two days after monitoring ends.
 */
final class JourneyItemMapper {

    static final Duration KEEP_AFTER_END = Duration.ofDays(2);

    private JourneyItemMapper() {
    }

    static Map<String, AttributeValue> toItem(JourneyRecord r, long version) {
        Journey j = r.journey();
        TrackerState t = r.tracker();
        Map<String, AttributeValue> item = new HashMap<>();
        put(item, "id", r.id());
        put(item, "country", r.country().name());
        put(item, "travellerType", r.travellerType().name());
        if (j.changeTime() != null) {
            item.put("changeMinutes", num(j.changeTime().toMinutes()));
        }
        put(item, "origin", j.origin());
        item.put("leg1Train", num(j.leg1Train()));
        put(item, "leg1Date", j.leg1Date().toString());
        put(item, "transfer", j.transfer());
        item.put("leg2Train", num(j.leg2Train()));
        put(item, "leg2Date", j.leg2Date().toString());
        put(item, "destination", j.destination());
        item.put("plan", AttributeValue.fromM(plan(r.plan())));
        item.put("extraChangeMinutes", num(j.extraChangeTime().toMinutes()));
        put(item, "status", r.status().name());
        put(item, "confirmedState", name(t.confirmed()));
        put(item, "pendingState", name(t.pending()));
        item.put("pendingCount", num(t.pendingCount()));
        put(item, "createdAt", str(r.createdAt()));
        put(item, "monitorFrom", r.monitorFrom().toString());
        put(item, "monitorUntil", r.monitorUntil().toString());
        if (r.lastCheck() != null) {
            item.put("lastCheck", AttributeValue.fromM(lastCheck(r.lastCheck())));
        }
        if (!r.history().isEmpty()) {
            item.put("history", AttributeValue.fromL(r.history().stream().map(e -> {
                Map<String, AttributeValue> x = new HashMap<>();
                put(x, "at", str(e.at()));
                put(x, "state", name(e.state()));
                if (e.chancePercent() != null) {
                    x.put("chancePercent", num(e.chancePercent()));
                }
                x.put("minutesToChange", num(e.minutesToChange()));
                put(x, "leg1Eta", str(e.leg1Eta()));
                return AttributeValue.fromM(x);
            }).toList()));
        }
        item.put("version", num(version));
        item.put("expiresAt", num(r.monitorUntil().plus(KEEP_AFTER_END).getEpochSecond()));
        return item;
    }

    static JourneyRecord fromItem(Map<String, AttributeValue> item) {
        String id = s(item, "id");
        Journey journey = new Journey(id, s(item, "origin"), (int) n(item, "leg1Train"),
                LocalDate.parse(s(item, "leg1Date")), s(item, "transfer"), (int) n(item, "leg2Train"),
                LocalDate.parse(s(item, "leg2Date")), s(item, "destination"),
                Duration.ofMinutes(n(item, "extraChangeMinutes")),
                item.containsKey("changeMinutes") ? Duration.ofMinutes(n(item, "changeMinutes")) : null);
        TrackerState tracker = new TrackerState(state(s(item, "confirmedState")),
                state(s(item, "pendingState")), (int) n(item, "pendingCount"));
        AttributeValue last = item.get("lastCheck");
        return new JourneyRecord(id, Country.of(s(item, "country")), journey, plan(item.get("plan").m()),
                TravellerType.of(s(item, "travellerType")),
                JourneyStatus.valueOf(s(item, "status")),
                tracker,
                instant(s(item, "createdAt")), instant(s(item, "monitorFrom")), instant(s(item, "monitorUntil")),
                last == null ? null : lastCheck(last.m()), n(item, "version"), history(item.get("history")));
    }

    private static Map<String, AttributeValue> plan(TripPlan p) {
        Map<String, AttributeValue> m = new HashMap<>();
        put(m, "leg1Label", p.leg1Label());
        put(m, "leg2Label", p.leg2Label());
        put(m, "leg1Departure", str(p.leg1Departure()));
        put(m, "leg1Arrival", str(p.leg1Arrival()));
        put(m, "leg2Departure", str(p.leg2Departure()));
        put(m, "leg2Arrival", str(p.leg2Arrival()));
        return m;
    }

    private static TripPlan plan(Map<String, AttributeValue> m) {
        return new TripPlan(s(m, "leg1Label"), s(m, "leg2Label"), instant(s(m, "leg1Departure")),
                instant(s(m, "leg1Arrival")), instant(s(m, "leg2Departure")), instant(s(m, "leg2Arrival")));
    }

    private static Map<String, AttributeValue> lastCheck(LastCheck c) {
        Map<String, AttributeValue> m = new HashMap<>();
        put(m, "checkedAt", str(c.checkedAt()));
        put(m, "state", name(c.state()));
        put(m, "rawState", name(c.rawState()));
        m.put("minutesToChange", num(c.minutesToChange()));
        put(m, "leg1Eta", str(c.leg1Eta()));
        put(m, "leg1EtaQuality", c.leg1EtaQuality());
        put(m, "leg1Track", c.leg1Track());
        put(m, "leg2Departure", str(c.leg2Departure()));
        put(m, "leg2Track", c.leg2Track());
        m.put("leg2Departed", AttributeValue.fromBool(c.leg2Departed()));
        m.put("minimumChangeMinutes", num(c.minimumChangeMinutes()));
        m.put("plannedChangeMinutes", num(c.plannedChangeMinutes()));
        if (!c.nextTrains().isEmpty()) {
            m.put("nextTrains", AttributeValue.fromL(c.nextTrains().stream().map(t -> {
                Map<String, AttributeValue> x = new HashMap<>();
                put(x, "train", t.train());
                put(x, "departure", str(t.departure()));
                put(x, "track", t.track());
                put(x, "arrival", str(t.arrival()));
                if (t.number() != null) {
                    x.put("number", num(t.number()));
                }
                put(x, "date", t.date());
                return AttributeValue.fromM(x);
            }).toList()));
        }
        if (c.chancePercent() != null) {
            m.put("chancePercent", num(c.chancePercent()));
        }
        put(m, "weather", c.weather());
        m.put("weatherExtraMinutes", num(c.weatherExtraMinutes()));
        put(m, "note", c.note());
        return m;
    }

    private static LastCheck lastCheck(Map<String, AttributeValue> m) {
        AttributeValue departed = m.get("leg2Departed");
        return new LastCheck(instant(s(m, "checkedAt")), state(s(m, "state")), state(s(m, "rawState")),
                n(m, "minutesToChange"), instant(s(m, "leg1Eta")), s(m, "leg1EtaQuality"), s(m, "leg1Track"),
                instant(s(m, "leg2Departure")), s(m, "leg2Track"),
                departed != null && Boolean.TRUE.equals(departed.bool()),
                n(m, "minimumChangeMinutes"), n(m, "plannedChangeMinutes"),
                nextTrains(m), m.containsKey("chancePercent") ? (int) n(m, "chancePercent") : null,
                s(m, "weather"), n(m, "weatherExtraMinutes"), s(m, "note"));
    }

    private static List<HistoryEvent> history(AttributeValue v) {
        if (v == null || !v.hasL()) {
            return List.of();
        }
        return v.l().stream().map(AttributeValue::m).map(x -> new HistoryEvent(instant(s(x, "at")), state(s(x, "state")),
                x.containsKey("chancePercent") ? (int) n(x, "chancePercent") : null, n(x, "minutesToChange"),
                instant(s(x, "leg1Eta")))).toList();
    }

    /** Reads "nextTrains"; items saved before it existed had a single "alternative" instead. */
    private static List<LastCheck.NextTrain> nextTrains(Map<String, AttributeValue> m) {
        AttributeValue list = m.get("nextTrains");
        if (list != null && list.hasL()) {
            return list.l().stream().map(AttributeValue::m).map(x -> new LastCheck.NextTrain(
                    s(x, "train"), instant(s(x, "departure")), s(x, "track"), instant(s(x, "arrival")),
                    x.containsKey("number") ? (int) n(x, "number") : null, s(x, "date"))).toList();
        }
        String old = s(m, "alternative");
        return old == null ? List.of()
                : List.of(new LastCheck.NextTrain(old, instant(s(m, "alternativeDeparture")), null, null));
    }

    // ---- small helpers: DynamoDB has no nulls, so a null value is simply left out ----

    private static void put(Map<String, AttributeValue> m, String key, String value) {
        if (value != null) {
            m.put(key, AttributeValue.fromS(value));
        }
    }

    private static AttributeValue num(long n) {
        return AttributeValue.fromN(Long.toString(n));
    }

    private static String s(Map<String, AttributeValue> m, String key) {
        AttributeValue v = m.get(key);
        return v == null ? null : v.s();
    }

    private static long n(Map<String, AttributeValue> m, String key) {
        AttributeValue v = m.get(key);
        return v == null || v.n() == null ? 0 : Long.parseLong(v.n());
    }

    private static String str(Instant t) {
        return t == null ? null : t.toString();
    }

    private static Instant instant(String s) {
        return s == null ? null : Instant.parse(s);
    }

    private static String name(RiskState s) {
        return s == null ? null : s.name();
    }

    /** Items saved before UNREACHABLE existed may say VERY_TIGHT, its old name. */
    private static RiskState state(String s) {
        return s == null ? null : RiskState.valueOf("VERY_TIGHT".equals(s) ? "UNREACHABLE" : s);
    }
}
