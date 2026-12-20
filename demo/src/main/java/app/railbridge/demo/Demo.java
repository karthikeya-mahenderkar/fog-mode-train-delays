package app.railbridge.demo;

import app.railbridge.engine.Alert;
import app.railbridge.engine.Assessment;
import app.railbridge.engine.CheckResult;
import app.railbridge.engine.time.TimeDisplay;

/** Shared bits for the command-line demos. */
final class Demo {

    /** Sent as the Digitraffic-User header, as Digitraffic asks clients to identify themselves. */
    static final String USER_AGENT = "railbridge/0.1";

    private Demo() {
    }

    static String summary(CheckResult r) {
        Assessment a = r.assessment();
        String pending = r.tracker().pending() == null ? ""
                : "  (" + r.tracker().pending() + " seen " + r.tracker().pendingCount() + "x)";
        return String.format("%s | ETA %s | %2d min to change (plan %d) | slack %+3d (margin %d, data %d min old) | raw %-7s → %s%s",
                TimeDisplay.time(r.checkedAt()),
                TimeDisplay.time(a.leg1Eta(), r.checkedAt()),
                Math.floorDiv(a.timeToChange().toSeconds(), 60),
                a.transferTime().toMinutes(),
                Math.floorDiv(a.slack().toSeconds(), 60),
                a.stalenessMargin().toMinutes(),
                a.leg1DataAge().toMinutes(),
                a.state(),
                r.tracker().confirmed(),
                pending);
    }

    static void printAlert(Alert alert) {
        String rule = "─".repeat(78);
        System.out.println(rule);
        System.out.println("  ALERT  " + alert.subject());
        System.out.println(rule);
        alert.body().lines().forEach(l -> System.out.println("  " + l));
        System.out.println(rule);
    }
}
