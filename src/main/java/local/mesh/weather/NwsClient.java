package local.mesh.weather;

import tools.jackson.databind.JsonNode;
import io.quarkus.cache.CacheResult;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** National Weather Service API (api.weather.gov): free, no key, US only. */
@ApplicationScoped
public class NwsClient {

    /** URLs of the daily and hourly forecasts for a grid point. */
    public record ForecastUrls(String daily, String hourly) {
    }

    @Inject
    JsonHttp http;

    /** Map coordinates to the forecast URLs for that NWS grid square (stable, so cached long). */
    @CacheResult(cacheName = "nws-points")
    public ForecastUrls forecastUrls(double latitude, double longitude) throws WeatherException {
        // NWS wants at most 4 decimal places.
        String url = String.format(Locale.ROOT, "https://api.weather.gov/points/%.4f,%.4f", latitude, longitude);
        try {
            JsonNode props = http.get(url)
                    .orElseThrow(() -> new WeatherException("No NWS forecast for that location"))
                    .path("properties");
            return new ForecastUrls(props.path("forecast").asString(), props.path("forecastHourly").asString());
        } catch (IOException e) {
            throw new WeatherException("NWS unavailable, try later", e);
        }
    }

    /** Fetch forecast periods from a daily or hourly forecast URL. */
    public List<Period> periods(String forecastUrl) throws WeatherException {
        JsonNode periods;
        try {
            periods = http.get(forecastUrl)
                    .orElseThrow(() -> new WeatherException("NWS forecast not found"))
                    .path("properties")
                    .path("periods");
        } catch (IOException e) {
            throw new WeatherException("NWS unavailable, try later", e);
        }
        List<Period> result = new ArrayList<>();
        for (JsonNode p : periods) {
            JsonNode precip = p.path("probabilityOfPrecipitation").path("value");
            result.add(new Period(
                    p.path("name").asString(),
                    p.path("isDaytime").asBoolean(),
                    p.path("temperature").asInt(),
                    p.path("temperatureUnit").asString("F"),
                    p.path("shortForecast").asString(),
                    p.path("windSpeed").asString(),
                    p.path("windDirection").asString(),
                    precip.isNumber() ? precip.asInt() : null));
        }
        if (result.isEmpty()) {
            throw new WeatherException("NWS returned no forecast");
        }
        return result;
    }
}
