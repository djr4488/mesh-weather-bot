package local.mesh.weather;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Turns NWS forecast periods into one short line for the mesh, e.g.
 * {@code Austin TX now 34F Cloudy NW 10mph | Tonight L25 Chance Light Snow 40% | Mon H41 Sunny}.
 */
public final class WeatherFormatter {

    private static final Map<String, String> DAYS = Map.of(
            "Monday", "Mon", "Tuesday", "Tue", "Wednesday", "Wed", "Thursday", "Thu",
            "Friday", "Fri", "Saturday", "Sat", "Sunday", "Sun");

    private WeatherFormatter() {
    }

    /**
     * @param now      first hourly period (current conditions)
     * @param daily    daily forecast periods; the first {@code periods} are used
     * @param maxBytes UTF-8 size limit; trailing forecast periods are dropped to fit
     */
    public static String format(Place place, Period now, List<Period> daily, int periods, int maxBytes) {
        List<String> segments = new ArrayList<>();
        segments.add(place.name() + " " + place.state() + " now " + now.temperature() + now.temperatureUnit()
                + " " + firstPart(now.shortForecast()) + wind(now));
        for (int i = 0; i < Math.min(periods, daily.size()); i++) {
            Period p = daily.get(i);
            segments.add(shortName(p.name()) + " " + (p.daytime() ? "H" : "L") + p.temperature()
                    + " " + firstPart(p.shortForecast()) + precip(p));
        }

        StringBuilder line = new StringBuilder(segments.getFirst());
        for (String segment : segments.subList(1, segments.size())) {
            String candidate = line + " | " + segment;
            if (utf8Length(candidate) > maxBytes) {
                break;
            }
            line.setLength(0);
            line.append(candidate);
        }
        return truncate(line.toString(), maxBytes);
    }

    /** "Chance Light Snow then Mostly Cloudy" -> "Chance Light Snow". */
    static String firstPart(String forecast) {
        int then = forecast.indexOf(" then ");
        return then > 0 ? forecast.substring(0, then) : forecast;
    }

    /** "Monday Night" -> "Mon night", "This Afternoon" -> "This aft"; holidays etc. pass through. */
    static String shortName(String name) {
        if (name.equals("This Afternoon")) {
            return "This aft";
        }
        String[] words = name.split(" ", 2);
        String day = DAYS.get(words[0]);
        if (day == null) {
            return name;
        }
        return words.length > 1 ? day + " " + words[1].toLowerCase() : day;
    }

    /** " NW 10mph", " NW 5-10mph", or "" when calm or missing. */
    static String wind(Period p) {
        String speed = p.windSpeed().replace(" to ", "-").replace(" mph", "mph").trim();
        if (speed.isEmpty() || speed.equals("0mph")) {
            return "";
        }
        return " " + (p.windDirection().isEmpty() ? "" : p.windDirection() + " ") + speed;
    }

    static String precip(Period p) {
        Integer chance = p.precipChance();
        return chance == null || chance == 0 ? "" : " " + chance + "%";
    }

    static int utf8Length(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }

    /** Cut to maxBytes without splitting a multi-byte character. */
    static String truncate(String s, int maxBytes) {
        if (utf8Length(s) <= maxBytes) {
            return s;
        }
        int end = s.length();
        while (end > 0 && utf8Length(s.substring(0, end)) > maxBytes) {
            end--;
        }
        return s.substring(0, end);
    }
}
