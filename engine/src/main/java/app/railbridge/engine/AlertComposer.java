package app.railbridge.engine;

import app.railbridge.engine.model.EstimateQuality;
import app.railbridge.engine.model.Journey;
import app.railbridge.engine.model.RiskState;
import app.railbridge.engine.model.Segment;
import app.railbridge.engine.time.TimeDisplay;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Builds the plain-text alert (email-friendly). Tone: calm and concrete. Say when the connecting
 * train leaves (and in how many minutes), how much time the passenger will have to reach it, what
 * we planned for and why, and what to do if it doesn't work. Never "missed" before the train has
 * actually left. All time formatting goes through {@link TimeDisplay}.
 */
public final class AlertComposer {

    public Alert compose(Journey journey, String leg1Label, String leg2Label, RiskState from, RiskState to,
                         Assessment a, List<Segment> alternatives, Instant now) {
        String station = journey.transfer();
        long change = minutes(a.timeToChange());
        long minimum = minutes(a.minimumTransfer());
        long leavesIn = minutes(Duration.between(now, a.leg2Departure()));
        String platform = "track " + track(a.leg2Track());
        boolean cancelled = to == RiskState.MISSED && !a.leg2Departed();
        String nextLabel = alternatives.isEmpty() ? null : alternatives.get(0).train().label();

        String subject = switch (to) {
            case SAFE -> "Railbridge: your connection at " + station + " is back on track";
            case AT_RISK -> "Railbridge: tight connection at " + station + ", " + change + " min to change";
            case UNREACHABLE -> "Railbridge: " + leg2Label + " at " + station + " is not reachable"
                    + (nextLabel != null ? "; take " + nextLabel + " instead" : "");
            case MISSED -> (cancelled
                    ? "Railbridge: connection at " + station + " not possible (train cancelled)"
                    : "Railbridge: " + leg2Label + " has left " + station)
                    + (nextLabel != null ? "; next train " + nextLabel : "");
        };

        StringBuilder body = new StringBuilder();
        body.append(switch (to) {
            case SAFE -> "Good news: you should make your connection at " + station + " again.";
            case AT_RISK -> "Your connection at " + station + " is getting tight, but you can make it "
                    + "if you go straight to " + platform + ".";
            case UNREACHABLE -> "You most likely can't make your connection at " + station + ". "
                    + (change >= 0
                    ? "You will have only about " + change + " min after you arrive, and changing trains here takes about "
                    + minimum + " min."
                    : leg2Label + " is expected to leave about " + (-change) + " min before you arrive.")
                    + (alternatives.isEmpty() ? "" : " Plan on the next train below instead.")
                    + " " + leg2Label + " has not left yet: if it is held or runs late, we'll email you.";
            case MISSED -> cancelled
                    ? "This connection won't work because a train is cancelled (see notes)."
                    : leg2Label + " left " + station + " at " + TimeDisplay.time(a.leg2Departure(), now)
                    + (change >= 0 ? ", " + change + " min after you arrived" : ", before you arrived")
                    + ". If you didn't make it, don't worry: the next train is below.";
        }).append("\n\n");

        body.append(String.format("%s %s %s at %s (%s, track %s).%n",
                leg1Label, a.leg1EtaQuality() == EstimateQuality.ACTUAL ? "arrived at" : "arrives at",
                station, TimeDisplay.time(a.leg1Eta(), now), describe(a), track(a.leg1Track())));
        if (a.leg2Departed()) {
            body.append(String.format("%s left %s at %s (%s).%n",
                    leg2Label, station, TimeDisplay.time(a.leg2Departure(), now), platform));
        } else {
            body.append(String.format("%s leaves %s at %s, in %s (%s).%n",
                    leg2Label, station, TimeDisplay.time(a.leg2Departure(), now), countdown(leavesIn), platform));
            if (change >= 0) {
                body.append("Time to reach it after you arrive: ").append(change).append(" min.\n");
            }
        }

        if (!cancelled) {
            body.append('\n').append(changeTimeExplanation(a, minimum)).append('\n');
            body.append("These times are approximate: they vary from person to person and station to station.\n");
        }
        if (!a.stalenessMargin().isZero() && !a.leg2Departed()) {
            body.append(String.format("The latest update for %s is %d min old, so we added %d min of caution.%n",
                    leg1Label, a.leg1DataAge().toMinutes(), minutes(a.stalenessMargin())));
        }

        if (!alternatives.isEmpty()) {
            boolean certain = to == RiskState.MISSED || to == RiskState.UNREACHABLE;
            body.append('\n').append(certain
                    ? (alternatives.size() == 1 ? "Next train" : "Next trains")
                    : "If you don't make it").append(":\n");
            for (Segment alt : alternatives) {
                body.append(String.format(" - %s leaves %s at %s (track %s) and arrives at %s at %s.%n",
                        alt.train().label(), station, TimeDisplay.time(alt.departure().best(), now),
                        track(alt.departure().track()), journey.destination(),
                        TimeDisplay.time(alt.arrival().best(), now)));
            }
        }
        if (to != RiskState.SAFE && alternatives.isEmpty()) {
            body.append(String.format("%nNo later train to %s found in the current data.%n", journey.destination()));
        }

        if (!a.notes().isEmpty()) {
            body.append("\nNotes:\n");
            a.notes().forEach(n -> body.append(" - ").append(n).append('\n'));
        }
        body.append("\nChecked ").append(TimeDisplay.dateTime(now)).append('\n');
        return new Alert(from, to, subject, body.toString());
    }

    /** E.g. "We plan for 5 min here: about 3 min to change trains, plus 2 min to change platform (track 7 → 3)." */
    private static String changeTimeExplanation(Assessment a, long minimum) {
        long total = minutes(a.transferTime());
        long extra = minutes(a.platformAllowance().minus(a.weather().extra()));
        long stationMinimum = minimum - minutes(a.personalExtra());
        String personal = a.personalExtra().isZero() ? ""
                : ", plus " + minutes(a.personalExtra()) + " min extra you asked for";
        String why;
        if (a.leg1Track() == null || a.leg2Track() == null) {
            why = ", plus " + extra + " min because the platform is not confirmed yet";
        } else if (a.leg1Track().equals(a.leg2Track())) {
            why = " (same platform, so no extra time)";
        } else {
            why = ", plus " + extra + " min to change platform (track " + a.leg1Track() + " → " + a.leg2Track() + ")";
        }
        String weather = a.weather().extra().isZero() ? ""
                : ", plus " + minutes(a.weather().extra()) + " min for the weather (" + a.weather().reason() + ")";
        return "We plan for " + total + " min here: about " + stationMinimum + " min to change trains" + why + personal
                + weather + ".";
    }

    private static String countdown(long minutes) {
        if (minutes <= 0) return "less than a minute";
        return minutes == 1 ? "1 min" : minutes + " min";
    }

    private static String describe(Assessment a) {
        return switch (a.leg1EtaQuality()) {
            case ACTUAL -> "actual time";
            case LIVE_ESTIMATE -> "live estimate";
            case SCHEDULE_ONLY -> "timetable only, no live estimate";
        };
    }

    private static String track(String track) {
        return track == null ? "not confirmed" : track;
    }

    /** Whole minutes, rounded down, so -30 s shows as -1 rather than 0. */
    static long minutes(Duration d) {
        return Math.floorDiv(d.toSeconds(), 60);
    }
}
