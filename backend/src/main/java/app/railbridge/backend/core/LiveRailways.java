package app.railbridge.backend.core;

import app.railbridge.data.digitraffic.DigitrafficClient;
import app.railbridge.data.railradar.RailRadarClient;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** The real railways, used by both Lambda and the local server. */
public final class LiveRailways {

    /** How long a RailRadar answer is reused: shorter than the 5-minute check interval. */
    static final Duration RAILRADAR_TRAIN_TTL = Duration.ofMinutes(4);
    static final Duration RAILRADAR_SEARCH_TTL = Duration.ofMinutes(10);

    private LiveRailways() {
    }

    /**
     * Finland always; India only when a RailRadar key is given (blank or null: Finland only).
     */
    public static Railways create(String digitrafficUser, String railRadarKey, Clock clock) {
        List<Railway> list = new ArrayList<>();
        DigitrafficClient digitraffic = new DigitrafficClient(digitrafficUser, clock);
        list.add(Railway.of(Country.FI, digitraffic, StationCatalogs.digitraffic(digitraffic, clock), clock));
        if (railRadarKey != null && !railRadarKey.isBlank()) {
            RailRadarClient railRadar = new RailRadarClient(railRadarKey, clock);
            list.add(Railway.of(Country.IN,
                    new CachingTrainDataSource(railRadar, clock, RAILRADAR_TRAIN_TTL, RAILRADAR_SEARCH_TTL),
                    StationCatalogs.railRadar(railRadar, clock), clock));
        }
        return new Railways(list);
    }
}
