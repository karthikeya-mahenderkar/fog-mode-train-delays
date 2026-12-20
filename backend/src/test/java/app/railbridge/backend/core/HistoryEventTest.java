package app.railbridge.backend.core;

import app.railbridge.engine.model.RiskState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HistoryEventTest {

    private static final Instant T = Instant.parse("2026-12-20T15:00:00Z");

    private static HistoryEvent e(int minute, RiskState s, Integer chance, long toChange) {
        return new HistoryEvent(T.plusSeconds(60L * minute), s, chance, toChange, T);
    }

    @Test
    @DisplayName("A line only when the state changes, the chance moves 10+ points, or the change time moves 2+ min")
    void onlyMeaningfulChanges() {
        List<HistoryEvent> h = List.of();
        h = HistoryEvent.append(h, e(0, RiskState.SAFE, 90, 12));       // first: kept
        h = HistoryEvent.append(h, e(1, RiskState.SAFE, 85, 11));       // small wobble: skipped
        h = HistoryEvent.append(h, e(2, RiskState.SAFE, 78, 11));       // -12 points: kept
        h = HistoryEvent.append(h, e(3, RiskState.SAFE, 75, 9));        // -2 min (vs 11): kept
        h = HistoryEvent.append(h, e(4, RiskState.AT_RISK, 72, 9));     // new state: kept
        assertEquals(List.of(0, 2, 3, 4), h.stream().map(x -> (int) ((x.at().getEpochSecond() - T.getEpochSecond()) / 60)).toList());
    }

    @Test
    @DisplayName("Keeps only the newest 20")
    void bounded() {
        List<HistoryEvent> h = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            h = new ArrayList<>(HistoryEvent.append(h, e(i, i % 2 == 0 ? RiskState.SAFE : RiskState.AT_RISK, 50, 5)));
        }
        assertEquals(HistoryEvent.KEEP, h.size());
        assertEquals(T.plusSeconds(60L * 29), h.getLast().at());
    }
}
