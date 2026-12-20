package app.railbridge.backend.core;

import app.railbridge.engine.model.RiskState;

import java.time.Instant;
import java.util.List;

/**
 * One line of a journey's "what changed" feed, e.g. "20:12 · Tight · 64% · 9 min to change".
 * Recorded only when something meaningful changes, so the feed stays short and readable.
 *
 * @param state           the state shown to the passenger
 * @param chancePercent   chance of making it, or null
 * @param minutesToChange leg 2's departure minus leg 1's arrival, at that check
 * @param leg1Eta         when leg 1 was expected at the change station
 */
public record HistoryEvent(Instant at, RiskState state, Integer chancePercent, long minutesToChange, Instant leg1Eta) {

    /** The feed keeps this many events, newest last. */
    public static final int KEEP = 20;

    /**
     * Worth a new line: the first check, a new state, the chance moving 10+ points, or the time
     * to change moving 2+ minutes.
     */
    public static boolean worthRecording(HistoryEvent last, HistoryEvent next) {
        if (last == null) {
            return true;
        }
        if (last.state() != next.state()) {
            return true;
        }
        if (last.chancePercent() != null && next.chancePercent() != null
                && Math.abs(last.chancePercent() - next.chancePercent()) >= 10) {
            return true;
        }
        return Math.abs(last.minutesToChange() - next.minutesToChange()) >= 2;
    }

    /** The history with {@code next} added if it's worth it, keeping only the newest {@link #KEEP}. */
    public static List<HistoryEvent> append(List<HistoryEvent> history, HistoryEvent next) {
        HistoryEvent last = history.isEmpty() ? null : history.getLast();
        if (!worthRecording(last, next)) {
            return history;
        }
        List<HistoryEvent> out = new java.util.ArrayList<>(history);
        out.add(next);
        return List.copyOf(out.size() > KEEP ? out.subList(out.size() - KEEP, out.size()) : out);
    }
}
