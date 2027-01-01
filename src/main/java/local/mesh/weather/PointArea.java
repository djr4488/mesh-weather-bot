package local.mesh.weather;

/**
 * Which state, county and forecast zone a point lies in, from api.weather.gov/points.
 *
 * @param state        two-letter state, e.g. TX
 * @param county       county zone URL, e.g. https://api.weather.gov/zones/county/TXC453
 * @param forecastZone forecast zone URL, e.g. https://api.weather.gov/zones/forecast/TXZ192
 */
public record PointArea(String state, String county, String forecastZone) {

    public boolean covers(Alert alert) {
        return alert.zones().contains(county) || alert.zones().contains(forecastZone);
    }
}
