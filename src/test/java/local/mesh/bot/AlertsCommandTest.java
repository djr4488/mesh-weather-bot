package local.mesh.bot;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AlertsCommandTest {

    private static AlertsCommand parse(String text) {
        return AlertsCommand.parse(text).orElseThrow();
    }

    @Test
    void locationDefaultsToTheSendersNode() {
        assertEquals(new AlertsCommand(false, false, null), parse("alerts"));
        assertEquals(new AlertsCommand(false, false, null), parse("Alerts loc"));
        assertEquals(new AlertsCommand(false, true, null), parse("alerts all"));
        assertEquals(new AlertsCommand(false, true, null), parse("  ALERTS ALL LOC "));
    }

    @Test
    void zips() {
        assertEquals(new AlertsCommand(false, false, "78701"), parse("alerts zip 78701"));
        assertEquals(new AlertsCommand(false, true, "78701"), parse("alerts all zip 78701"));
        assertEquals(new AlertsCommand(false, false, "78701"), parse("alert 78701"));
    }

    @Test
    void helpAndNonsenseGiveHelp() {
        assertTrue(parse("alerts help").help());
        assertTrue(parse("alerts zip 7870").help());
        assertTrue(parse("alerts please").help());
    }

    @Test
    void otherMessagesAreNotCommands() {
        assertEquals(Optional.empty(), AlertsCommand.parse("weather 78701"));
        assertEquals(Optional.empty(), AlertsCommand.parse("alertness is key"));
        assertEquals(Optional.empty(), AlertsCommand.parse("any alerts?"));
    }

    @Test
    void helpFitsInOneMessage() {
        String help = AlertsCommand.help(25);
        assertTrue(help.getBytes(StandardCharsets.UTF_8).length <= 200, help);
        assertTrue(help.contains("78701"));
    }
}
