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

    @Test
    void usage() {
        assertTrue(bot.replyFor(null).startsWith("Send:"));
        assertTrue(bot.replyFor("abc").startsWith("Need a 5-digit"));
    }
}
