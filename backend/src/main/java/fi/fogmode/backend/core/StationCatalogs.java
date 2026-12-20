package fi.fogmode.backend.core;

import fi.fogmode.data.digitraffic.DigitrafficClient;
import fi.fogmode.data.digitraffic.StationDto;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;

/** Station catalogs: Digitraffic's list of Finnish passenger stations, cached for a day. */
public final class StationCatalogs {

    static final Duration REFRESH = Duration.ofDays(1);

    private StationCatalogs() {
    }

    public static StationCatalog digitraffic(DigitrafficClient client, Clock clock) {
        return cached(() -> passengerStations(client.stations()), clock);
    }

    /** Finnish stations with passenger traffic; "Helsinki asema" becomes "Helsinki". */
    static List<Station> passengerStations(List<StationDto> all) {
        return all.stream()
                .filter(s -> s.passengerTraffic() && "FI".equals(s.countryCode()))
                .map(s -> new Station(s.stationShortCode(), s.stationName().replaceFirst(" asema$", "")))
                .sorted(Comparator.comparing(Station::name))
                .toList();
    }

    /** Loads once, then again after a day. A failed reload keeps the old list. */
    static StationCatalog cached(Supplier<List<Station>> loader, Clock clock) {
        return new StationCatalog() {
            private List<Station> stations;
            private Instant loadedAt;

            @Override
            public synchronized List<Station> stations() {
                Instant now = clock.instant();
                if (stations == null || Duration.between(loadedAt, now).compareTo(REFRESH) > 0) {
                    try {
                        stations = loader.get();
                        loadedAt = now;
                    } catch (RuntimeException e) {
                        if (stations == null) {
                            throw e;
                        }
                    }
                }
                return stations;
            }
        };
    }
}
