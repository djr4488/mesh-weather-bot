package local.mesh.weather;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

/**
 * An active NWS alert, reduced to what the mesh reply needs.
 *
 * @param id        NWS alert id
 * @param event     e.g. "Tornado Warning", "Winter Storm Watch"
 * @param ends      when it ends, in the issuing office's time zone (NWS "ends", else "expires"); may be null
 * @param polygons  outlines of the warned area as rings of [longitude, latitude] pairs; empty for alerts
 *                  issued for whole counties or zones (most watches and winter alerts)
 * @param zones     the county and forecast-zone URLs it covers, e.g. https://api.weather.gov/zones/county/TXC453
 */
public record Alert(String id, String event, OffsetDateTime ends, List<List<double[]>> polygons, Set<String> zones) {

    public enum Kind { WARNING, WATCH, OTHER }

    public Kind kind() {
        if (event.endsWith("Warning")) {
            return Kind.WARNING;
        }
        return event.endsWith("Watch") ? Kind.WATCH : Kind.OTHER;
    }
}
