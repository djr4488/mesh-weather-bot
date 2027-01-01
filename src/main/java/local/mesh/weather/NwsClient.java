package local.mesh.weather;

import tools.jackson.databind.JsonNode;
import io.quarkus.cache.CacheResult;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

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

    /**
     * The state, county and forecast zone a point lies in. Callers round coordinates to 2 decimals (about
     * 1 km) so nearby requests share cache entries; zone boundaries don't move, so this is cached long.
     *
     * @throws WeatherException "outside NWS coverage" for points the NWS doesn't serve (ocean, abroad)
     */
    @CacheResult(cacheName = "nws-areas")
    public PointArea area(double latitude, double longitude) throws WeatherException {
        String url = String.format(Locale.ROOT, "https://api.weather.gov/points/%.4f,%.4f", latitude, longitude);
        try {
            JsonNode props = http.get(url)
                    .orElseThrow(() -> new WeatherException("That location is outside NWS coverage"))
                    .path("properties");
            return new PointArea(
                    props.path("relativeLocation").path("properties").path("state").asString(),
                    props.path("county").asString(),
                    props.path("forecastZone").asString());
        } catch (IOException e) {
            throw new WeatherException("NWS unavailable, try later", e);
        }
    }

    /** Active, real (not test) alerts for one state; cached briefly so a burst of requests costs one call. */
    @CacheResult(cacheName = "nws-alerts")
    public List<Alert> activeAlerts(String state) throws WeatherException {
        JsonNode features;
        try {
            features = http.get("https://api.weather.gov/alerts/active?status=actual&area=" + state)
                    .orElseThrow(() -> new WeatherException("NWS alerts not found for " + state))
                    .path("features");
        } catch (IOException e) {
            throw new WeatherException("NWS unavailable, try later", e);
        }
        return parseAlerts(features);
    }

    static List<Alert> parseAlerts(JsonNode features) {
        List<Alert> alerts = new ArrayList<>();
        for (JsonNode f : features) {
            JsonNode p = f.path("properties");
            if ("Cancel".equals(p.path("messageType").asString())) {
                continue;
            }
            Set<String> zones = new HashSet<>();
            p.path("affectedZones").forEach(z -> zones.add(z.asString()));
            alerts.add(new Alert(
                    p.path("id").asString(),
                    p.path("event").asString(),
                    time(p.path("ends")) != null ? time(p.path("ends")) : time(p.path("expires")),
                    polygons(f.path("geometry")),
                    Set.copyOf(zones)));
        }
        return alerts;
    }

    private static OffsetDateTime time(JsonNode node) {
        if (!node.isString() || node.asString().isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(node.asString());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** GeoJSON Polygon or MultiPolygon to outer rings of [lon, lat]; holes are ignored. */
    private static List<List<double[]>> polygons(JsonNode geometry) {
        List<List<double[]>> rings = new ArrayList<>();
        String type = geometry.path("type").asString();
        if ("Polygon".equals(type)) {
            rings.add(ring(geometry.path("coordinates").path(0)));
        } else if ("MultiPolygon".equals(type)) {
            for (JsonNode polygon : geometry.path("coordinates")) {
                rings.add(ring(polygon.path(0)));
            }
        }
        rings.removeIf(List::isEmpty);
        return rings;
    }

    private static List<double[]> ring(JsonNode coordinates) {
        List<double[]> ring = new ArrayList<>();
        for (JsonNode c : coordinates) {
            ring.add(new double[]{c.path(0).asDouble(), c.path(1).asDouble()});
        }
        return ring;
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
