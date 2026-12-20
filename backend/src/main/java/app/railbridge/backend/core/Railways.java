package app.railbridge.backend.core;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** The railways this server can watch (India only when a RailRadar key is configured). */
public final class Railways {

    private final Map<Country, Railway> byCountry = new EnumMap<>(Country.class);

    public Railways(List<Railway> railways) {
        railways.forEach(r -> byCountry.put(r.country(), r));
        if (byCountry.isEmpty()) {
            throw new IllegalArgumentException("at least one railway is needed");
        }
    }

    public static Railways of(Railway... railways) {
        return new Railways(List.of(railways));
    }

    public Railway get(Country country) {
        Railway r = byCountry.get(country);
        if (r == null) {
            throw new InvalidRequestException(country.displayName() + " is not available on this server.");
        }
        return r;
    }

    public List<Country> countries() {
        return List.copyOf(byCountry.keySet());
    }
}
