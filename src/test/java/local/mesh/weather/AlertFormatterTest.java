package local.mesh.weather;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AlertFormatterTest {

    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-05-20T08:10:00-05:00");

    private static Alert alert(String event, String ends) {
        return new Alert(event + ends, event, ends == null ? null : OffsetDateTime.parse(ends), List.of(), Set.of());
    }

    private static String format(List<NearbyAlert> alerts, boolean approximate, boolean all) {
        return AlertFormatter.format(alerts, "78701 Austin TX", approximate, all, 25, 200, NOW);
    }

    @Test
    void nothingNearby() {
        assertEquals("No warnings within 25mi of 78701 Austin TX.", format(List.of(), true, false));
        assertEquals("No warnings or watches within 25mi of 78701 Austin TX.", format(List.of(), true, true));
    }

    @Test
    void warningsWithDistanceAndTime() {
        String reply = format(List.of(
                new NearbyAlert(alert("Tornado Warning", "2026-05-20T08:54:00-05:00"), false, 12.4, "NW"),
                new NearbyAlert(alert("Severe Thunderstorm Warning", "2026-05-20T09:15:00-05:00"), true, 0.0, null)),
                true, false);
        assertEquals("⚠ Tornado Warning til 8:54a, ~12mi NW; Svr Tstorm Warning til 9:15a, ~here. "
                + "Near 78701 Austin TX", reply);
    }

    @Test
    void exactPositionsDropTheTilde() {
        String reply = format(List.of(
                new NearbyAlert(alert("Flash Flood Warning", "2026-05-20T12:00:00-05:00"), false, 3.0, "S")),
                false, false);
        assertEquals("⚠ Flash Flood Warning til 12p, 3mi S. Near 78701 Austin TX", reply);
    }

    @Test
    void zoneAlertsAndOtherDays() {
        String reply = format(List.of(
                new NearbyAlert(alert("Tornado Watch", "2026-05-20T14:00:00-05:00"), true, null, null),
                new NearbyAlert(alert("Winter Storm Watch", "2026-05-22T18:00:00-06:00"), false, null, "SW")),
                true, true);
        assertEquals("⚠ Tornado Watch til 2p, your area; Winter Storm Watch til Fri 6p, nearby SW. "
                + "Near 78701 Austin TX", reply);
    }

    @Test
    void repeatsOfOneEventShowTheNearestWithACount() {
        List<NearbyAlert> floods = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            floods.add(new NearbyAlert(alert("Flood Warning", "2026-05-20T23:00:00-05:00"), i == 0, (double) i,
                    i == 0 ? null : "N"));
        }
        assertEquals("⚠ Flood Warning til 11p, ~here (+8 more). Near 78701 Austin TX", format(floods, true, false));
    }

    @Test
    void longListsAreCutWithACount() {
        String[] events = {"Tornado Warning", "Severe Thunderstorm Warning", "Flash Flood Warning", "Flood Warning",
                "Extreme Wind Warning", "Winter Storm Warning", "Blizzard Warning", "High Wind Warning",
                "Ice Storm Warning", "Excessive Heat Warning"};
        List<NearbyAlert> many = new ArrayList<>();
        for (int i = 0; i < events.length; i++) {
            many.add(new NearbyAlert(alert(events[i], "2026-05-20T09:" + (10 + i) + ":00-05:00"), false, i + 1.0, "W"));
        }
        String reply = format(many, true, false);
        assertTrue(reply.getBytes(StandardCharsets.UTF_8).length <= 200, reply);
        assertTrue(reply.matches(".* \\+\\d+ more\\. Near 78701 Austin TX$"), reply);
        assertTrue(reply.startsWith("⚠ Tornado Warning til 9:10a, ~1mi W; Svr Tstorm Warning til 9:11a, ~2mi W; "), reply);
    }
}
