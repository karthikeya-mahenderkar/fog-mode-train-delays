package app.railbridge.engine;

import app.railbridge.engine.model.Segment;
import app.railbridge.engine.model.TrainStatus;
import app.railbridge.engine.policy.TransferTimePolicy;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static app.railbridge.engine.Trains.JOURNEY;
import static app.railbridge.engine.Trains.at;
import static app.railbridge.engine.Trains.train;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AlternativeFinderTest {

    private final AlternativeFinder finder = new AlternativeFinder(TransferTimePolicy.defaults());

    private static TrainStatus pslToLpv(int number, String dep, String track) {
        return train(number, "E " + number).dep("PSL", dep).est(dep).track(track).arr("LPV", "17:30").build();
    }

    @Test
    @DisplayName("Picks the earliest catchable train, skipping leg 2, cancelled and too-early trains")
    void picksEarliestCatchable() {
        List<TrainStatus> candidates = List.of(
                pslToLpv(2002, "16:45", "7"),                 // the original leg 2: excluded
                pslToLpv(3001, "16:36", "7"),                 // ready 16:34 + 3 min = 16:37: too early
                train(3002, "E 3002").cancelled().dep("PSL", "16:40").track("7").arr("LPV", "17:00").build(),
                pslToLpv(3004, "16:50", "3"),
                pslToLpv(3003, "16:38", "7"));                // catchable, same platform

        Optional<Segment> next = finder.findNext(JOURNEY, candidates, at("16:34"), "7");

        assertTrue(next.isPresent());
        assertEquals(3003, next.get().train().number());
    }

    @Test
    @DisplayName("Platform matters: a different platform needs 2 extra minutes")
    void platformAffectsCatchability() {
        List<TrainStatus> candidates = List.of(pslToLpv(3001, "16:38", "3"), pslToLpv(3002, "16:48", "3"));

        Optional<Segment> next = finder.findNext(JOURNEY, candidates, at("16:34"), "7");

        assertEquals(3002, next.orElseThrow().train().number());
    }

    @Test
    @DisplayName("No candidates → empty, not an error")
    void noneFound() {
        assertTrue(finder.findNext(JOURNEY, List.of(), at("16:34"), "7").isEmpty());
    }

    @Test
    @DisplayName("Lists up to N catchable trains, earliest first")
    void listsSeveral() {
        List<TrainStatus> candidates = List.of(pslToLpv(3005, "17:10", "7"), pslToLpv(3003, "16:38", "7"),
                pslToLpv(3004, "16:50", "3"), pslToLpv(3006, "17:20", "7"));

        List<Segment> next = finder.findNext(JOURNEY, candidates, at("16:34"), "7", 3);

        assertEquals(List.of(3003, 3004, 3005), next.stream().map(s -> s.train().number()).toList());
    }
}
