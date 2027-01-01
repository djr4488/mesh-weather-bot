package local.mesh.weather;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NwsAlertParsingTest {

    // Trimmed from a real api.weather.gov/alerts/active response.
    private static final String FEATURES = """
            [
              {"geometry": {"type": "Polygon", "coordinates": [[[-97.70,30.30],[-97.60,30.30],[-97.60,30.40],[-97.70,30.30]]]},
               "properties": {"id": "urn:a1", "event": "Tornado Warning", "messageType": "Alert",
                              "ends": "2026-05-20T08:54:00-05:00", "expires": "2026-05-20T08:54:00-05:00",
                              "affectedZones": ["https://api.weather.gov/zones/county/TXC453"]}},
              {"geometry": null,
               "properties": {"id": "urn:a2", "event": "Winter Storm Watch", "messageType": "Update",
                              "ends": null, "expires": "2026-05-21T06:00:00-05:00",
                              "affectedZones": ["https://api.weather.gov/zones/forecast/TXZ192"]}},
              {"geometry": null,
               "properties": {"id": "urn:a3", "event": "Tornado Warning", "messageType": "Cancel",
                              "expires": "2026-05-20T08:30:00-05:00", "affectedZones": []}},
              {"geometry": null,
               "properties": {"id": "urn:a4", "event": "Dense Fog Advisory", "messageType": "Alert",
                              "affectedZones": []}}
            ]
            """;

    @Test
    void parsesPolygonsZonesAndTimes() {
        List<Alert> alerts = NwsClient.parseAlerts(JsonMapper.builder().build().readTree(FEATURES));
        assertEquals(List.of("urn:a1", "urn:a2", "urn:a4"), alerts.stream().map(Alert::id).toList(),
                "cancellations are dropped");

        Alert tornado = alerts.get(0);
        assertEquals(Alert.Kind.WARNING, tornado.kind());
        assertEquals(1, tornado.polygons().size());
        assertEquals(-97.70, tornado.polygons().getFirst().getFirst()[0]);
        assertEquals(8, tornado.ends().getHour());

        Alert watch = alerts.get(1);
        assertEquals(Alert.Kind.WATCH, watch.kind());
        assertTrue(watch.polygons().isEmpty());
        assertEquals(6, watch.ends().getHour(), "falls back to expires when there is no end time");
        assertTrue(new PointArea("TX", "https://api.weather.gov/zones/county/TXC453",
                "https://api.weather.gov/zones/forecast/TXZ192").covers(watch));

        assertEquals(Alert.Kind.OTHER, alerts.get(2).kind());
        assertNull(alerts.get(2).ends());
    }
}
