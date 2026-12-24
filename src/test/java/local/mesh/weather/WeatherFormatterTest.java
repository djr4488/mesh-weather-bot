package local.mesh.weather;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeatherFormatterTest {

    private static final Place AUSTIN = new Place("78701", "Austin", "TX", 30.27, -97.74);
    private static final Period NOW =
            new Period("", false, 34, "F", "Cloudy", "10 mph", "NW", null);
    private static final List<Period> DAILY = List.of(
            new Period("Tonight", false, 25, "F", "Chance Light Snow then Mostly Cloudy", "5 to 10 mph", "N", 40),
            new Period("Monday", true, 41, "F", "Sunny", "5 mph", "S", 0),
            new Period("Monday Night", false, 28, "F", "Clear", "5 mph", "S", null));

    @Test
    void formatsOneLine() {
        assertEquals("Austin TX now 34F Cloudy NW 10mph | Tonight L25 Chance Light Snow 40% | Mon H41 Sunny",
                WeatherFormatter.format(AUSTIN, NOW, DAILY, 2, 200));
    }

    @Test
    void dropsTrailingPeriodsToFit() {
        String line = WeatherFormatter.format(AUSTIN, NOW, DAILY, 3, 70);
        assertEquals("Austin TX now 34F Cloudy NW 10mph | Tonight L25 Chance Light Snow 40%", line);
        assertTrue(WeatherFormatter.utf8Length(line) <= 70);
    }

    @Test
    void shortensNames() {
        assertEquals("Mon night", WeatherFormatter.shortName("Monday Night"));
        assertEquals("This aft", WeatherFormatter.shortName("This Afternoon"));
        assertEquals("Christmas Day", WeatherFormatter.shortName("Christmas Day"));
    }

    @Test
    void calmWindIsOmitted() {
        assertEquals("", WeatherFormatter.wind(new Period("", true, 50, "F", "Sunny", "0 mph", "", null)));
    }

    @Test
    void truncatesWithoutSplittingCharacters() {
        assertEquals("ab", WeatherFormatter.truncate("ab°c", 3));
    }
}
