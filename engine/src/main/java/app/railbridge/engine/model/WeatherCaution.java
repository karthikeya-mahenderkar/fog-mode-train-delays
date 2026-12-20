package app.railbridge.engine.model;

import java.time.Duration;
import java.util.Objects;

/**
 * Extra walking time at the transfer station because of the weather (icy platforms in heavy
 * snow, poor visibility in fog), and what the weather is, for the page.
 *
 * <p>It is added to the <i>planned</i> change time only, never to the minimum: weather can make
 * a connection "tight" but never "not reachable" on its own. Train delays are not estimated from
 * the weather, because the live train data already includes them.
 *
 * @param extra   extra minutes on top of the planned change time (zero in normal weather)
 * @param summary e.g. "-14°C, heavy snow, visibility 300 m"; null when no weather is known
 * @param reason  why extra time was added, e.g. "heavy snow"; null when {@code extra} is zero
 */
public record WeatherCaution(Duration extra, String summary, String reason) {

    public static final WeatherCaution NONE = new WeatherCaution(Duration.ZERO, null, null);

    public WeatherCaution {
        Objects.requireNonNull(extra, "extra");
        if (extra.isNegative()) {
            throw new IllegalArgumentException("extra must not be negative");
        }
    }
}
