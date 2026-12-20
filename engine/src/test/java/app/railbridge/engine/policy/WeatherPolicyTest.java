package app.railbridge.engine.policy;

import app.railbridge.engine.model.WeatherCaution;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class WeatherPolicyTest {

    @Test
    @DisplayName("Heavy snow and freezing rain +2, fog +1, normal weather nothing")
    void rules() {
        WeatherCaution snow = WeatherPolicy.caution(-14, 75, 300.0);
        assertEquals(Duration.ofMinutes(2), snow.extra());
        assertEquals("heavy snow", snow.reason());
        assertEquals("-14°C, heavy snow, visibility 300 m", snow.summary());

        assertEquals(Duration.ofMinutes(2), WeatherPolicy.caution(-1, 67, null).extra());
        assertEquals(Duration.ofMinutes(1), WeatherPolicy.caution(12, 45, 150.0).extra());
        assertEquals(Duration.ofMinutes(1), WeatherPolicy.caution(12, 3, 150.0).extra(), "visibility alone");

        WeatherCaution fine = WeatherPolicy.caution(1.7, 3, 14780.0);
        assertEquals(Duration.ZERO, fine.extra());
        assertNull(fine.reason());
        assertEquals("2°C, overcast", fine.summary(), "good visibility is not mentioned");
    }
}
