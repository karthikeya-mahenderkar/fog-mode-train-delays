package app.railbridge.backend.core;

import app.railbridge.engine.JourneyMonitor;
import app.railbridge.engine.TrainDataSource;

import java.time.Clock;
import java.util.Optional;

/** One country's railway: where its train data and stations come from, wired to the engine. */
public record Railway(Country country, TrainDataSource trains, StationCatalog stations, JourneyMonitor monitor,
                      TrainSearch search) {

    public static Railway of(Country country, TrainDataSource trains, StationCatalog stations, Clock clock) {
        return new Railway(country, trains, stations, JourneyMonitor.withDefaults(trains, clock),
                new TrainSearch(trains, clock));
    }

    public Optional<Station> station(String code) {
        return stations.stations().stream().filter(s -> s.code().equals(code)).findFirst();
    }
}
