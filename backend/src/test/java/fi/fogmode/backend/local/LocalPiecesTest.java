package fi.fogmode.backend.local;

import fi.fogmode.engine.Alert;
import fi.fogmode.engine.model.RiskState;
import fi.fogmode.engine.time.SettableClock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalPiecesTest {

    static final Instant T = Instant.parse("2026-12-17T16:05:00Z");

    @Test
    @DisplayName("Local scheduler: once a minute from 'from' to 'until', no catch-up storm, then removed")
    void scheduler() {
        LocalScheduler s = new LocalScheduler();
        List<String> runs = new ArrayList<>();
        s.schedule("a", T, T.plus(Duration.ofMinutes(3)));

        s.runDue(T.minusSeconds(1), runs::add);
        s.runDue(T, runs::add);
        s.runDue(T.plusSeconds(30), runs::add);
        s.runDue(T.plusSeconds(60), runs::add);
        assertEquals(List.of("a", "a"), runs);

        s.runDue(T.plus(Duration.ofMinutes(2).plusSeconds(50)), runs::add); // late tick: run once
        s.runDue(T.plus(Duration.ofMinutes(2).plusSeconds(55)), runs::add);
        assertEquals(3, runs.size());

        s.runDue(T.plus(Duration.ofMinutes(4)), runs::add);
        assertTrue(s.isEmpty(), "deleted after its end date");
    }

    @Test
    @DisplayName("Outbox: a confirmation email first; alerts only after 'confirming'")
    void outbox() {
        OutboxNotifier n = new OutboxNotifier(new SettableClock(T));
        String sub = n.subscribe("a@b.fi");
        assertEquals("AWS Notification - Subscription Confirmation", n.outbox().getFirst().subject());
        assertFalse(n.isConfirmed(sub));

        Alert alert = new Alert(null, RiskState.AT_RISK, "Fog Mode: tight", "body");
        n.send("a@b.fi", alert);
        assertEquals(1, n.outbox().size(), "not delivered before confirming");

        n.confirm("a@b.fi");
        assertTrue(n.isConfirmed(sub));
        n.send("a@b.fi", alert);
        assertEquals("Fog Mode: tight", n.outbox().get(1).subject());
        n.subscribe("a@b.fi");
        assertEquals(2, n.outbox().size(), "no second confirmation email once confirmed");
    }
}
