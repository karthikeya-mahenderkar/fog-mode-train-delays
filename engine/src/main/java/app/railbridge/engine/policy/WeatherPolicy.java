package app.railbridge.engine.policy;

import app.railbridge.engine.model.WeatherCaution;

import java.time.Duration;
import java.util.Locale;

/**
 * From the weather at the transfer station to extra walking time (assumptions, easy to tune):
 *
 * <pre>
 * freezing rain / freezing drizzle   +2 min  (icy platforms and stairs)
 * heavy snow / heavy snow showers    +2 min
 * fog, or visibility under 200 m     +1 min  (signs and platforms harder to find)
 * anything else                       0
 * </pre>
 *
 * Weather codes are the WMO codes Open-Meteo uses.
 */
public final class WeatherPolicy {

    private WeatherPolicy() {
    }

    public static WeatherCaution caution(double temperatureC, int weatherCode, Double visibilityM) {
        String sky = describe(weatherCode);
        StringBuilder summary = new StringBuilder(String.format(Locale.ROOT, "%.0f°C, %s", temperatureC, sky));
        if (visibilityM != null && visibilityM < 5000) {
            summary.append(String.format(Locale.ROOT, ", visibility %.0f m", visibilityM));
        }
        Duration extra = Duration.ZERO;
        String reason = null;
        if (weatherCode == 56 || weatherCode == 57 || weatherCode == 66 || weatherCode == 67) {
            extra = Duration.ofMinutes(2);
            reason = "freezing rain, icy platforms";
        } else if (weatherCode == 75 || weatherCode == 86) {
            extra = Duration.ofMinutes(2);
            reason = "heavy snow";
        } else if (weatherCode == 45 || weatherCode == 48 || (visibilityM != null && visibilityM < 200)) {
            extra = Duration.ofMinutes(1);
            reason = "fog";
        }
        return new WeatherCaution(extra, summary.toString(), reason);
    }

    static String describe(int code) {
        return switch (code) {
            case 0 -> "clear";
            case 1, 2 -> "partly cloudy";
            case 3 -> "overcast";
            case 45, 48 -> "fog";
            case 51, 53, 55 -> "drizzle";
            case 56, 57 -> "freezing drizzle";
            case 61, 63 -> "rain";
            case 65 -> "heavy rain";
            case 66, 67 -> "freezing rain";
            case 71, 73, 77 -> "snow";
            case 75 -> "heavy snow";
            case 80, 81, 82 -> "rain showers";
            case 85 -> "snow showers";
            case 86 -> "heavy snow showers";
            case 95, 96, 99 -> "thunderstorm";
            default -> "weather code " + code;
        };
    }
}
