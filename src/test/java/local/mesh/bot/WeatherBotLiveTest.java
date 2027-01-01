package local.mesh.bot;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Hits the real zip and NWS APIs. Run with: ./mvnw test -Dlive=true -Dlive.zip=10001
 */
@QuarkusTest
@EnabledIfSystemProperty(named = "live", matches = "true")
class WeatherBotLiveTest {

    @Inject
    WeatherBot bot;

    @Test
    void realForecast() {
        String reply = bot.replyFor(System.getProperty("live.zip", "10001"));
        System.out.println("REPLY (" + reply.length() + " chars): " + reply);
        assertTrue(reply.contains(" now "), reply);
    }

    @Test
    void unknownZip() {
        String reply = bot.replyFor("00000");
        System.out.println("REPLY: " + reply);
        assertTrue(reply.contains("not found"), reply);
    }

    /** Run with -Dlive.lat=… -Dlive.lon=… to see the alerts reply for a point (uses the real NWS API). */
    @Test
    void alertsNearAPoint() throws Exception {
        double lat = Double.parseDouble(System.getProperty("live.lat", "30.27"));
        double lon = Double.parseDouble(System.getProperty("live.lon", "-97.74"));
        var found = alerts.near(lat, lon, true);
        String reply = local.mesh.weather.AlertFormatter.format(found, "test point", false, true,
                alerts.radiusMiles(), 200, java.time.OffsetDateTime.now());
        System.out.println("ALERTS (" + reply.getBytes(java.nio.charset.StandardCharsets.UTF_8).length
                + " bytes): " + reply);
        System.out.println("ALERTS zip: " + bot.alertsReplyFor(new AlertsCommand(false, false, "78701"), 0));
        System.out.println("ALERTS help: " + bot.alertsReplyFor(new AlertsCommand(true, false, null), 0));
        System.out.println("ALERTS no position: " + bot.alertsReplyFor(new AlertsCommand(false, false, null), 0));
    }

    @Inject
    local.mesh.weather.AlertService alerts;

    @Test
    void usage() {
        assertTrue(bot.replyFor(null).startsWith("Send:"));
        assertTrue(bot.replyFor("abc").startsWith("Need a 5-digit"));
    }
}
