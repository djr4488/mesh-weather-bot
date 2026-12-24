package local.mesh.bot;

import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;
import local.mesh.radio.MeshConnection;
import local.mesh.radio.TextMessage;
import local.mesh.weather.WeatherException;
import local.mesh.weather.WeatherService;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Answers "weather 78701" / "wx 78701" with a one-line forecast, sent back as a direct message.
 * Anything that is not a weather command is ignored, so people can still DM the node owner normally.
 */
@ApplicationScoped
public class WeatherBot {

    private static final Logger LOG = Logger.getLogger(WeatherBot.class);
    private static final Pattern COMMAND =
            Pattern.compile("^\\s*(?:weather|wx)(?:\\s+(\\S+))?\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern ZIP = Pattern.compile("\\d{5}");
    static final String USAGE = "Send: weather <zip>  e.g. weather 10001";

    @Inject
    MeshConnection mesh;

    @Inject
    WeatherService weather;

    @ConfigProperty(name = "bot.direct-messages-only", defaultValue = "true")
    boolean directMessagesOnly;

    @ConfigProperty(name = "bot.rate-limit", defaultValue = "30s")
    Duration rateLimit;

    @ConfigProperty(name = "bot.max-message-age", defaultValue = "10m")
    Duration maxMessageAge;

    private final Map<Long, Instant> lastRequest = new ConcurrentHashMap<>();

    void onText(@ObservesAsync TextMessage msg) {
        long me = mesh.myNodeNum();
        if (msg.from() == me) {
            return;
        }
        if (directMessagesOnly && msg.to() != me) {
            return;
        }
        Matcher m = COMMAND.matcher(msg.text());
        if (!m.matches()) {
            return;
        }
        if (msg.received().isBefore(Instant.now().minus(maxMessageAge))) {
            LOG.debugf("Ignoring stale request from !%08x", msg.from());
            return;
        }
        if (isRateLimited(msg.from())) {
            LOG.infof("Rate-limited !%08x", msg.from());
            return;
        }

        String reply = replyFor(m.group(1));
        LOG.infof("!%08x: \"%s\" -> \"%s\"", msg.from(), msg.text().trim(), reply);
        try {
            mesh.sendText(msg.from(), msg.channel(), reply, msg.id());
        } catch (IOException e) {
            LOG.warnf("Could not send reply to !%08x: %s", msg.from(), e.getMessage());
        }
    }

    String replyFor(String argument) {
        if (argument == null) {
            return USAGE;
        }
        if (!ZIP.matcher(argument).matches()) {
            return "Need a 5-digit US zip. " + USAGE;
        }
        try {
            return weather.summaryFor(argument);
        } catch (WeatherException e) {
            if (e.getCause() != null) {
                LOG.warnf("Weather lookup for %s failed: %s", argument, e.getCause().toString());
            }
            return e.getMessage();
        }
    }

    private boolean isRateLimited(long node) {
        Instant now = Instant.now();
        Instant previous = lastRequest.put(node, now);
        return previous != null && previous.plus(rateLimit).isAfter(now);
    }

    @Scheduled(every = "1h")
    void pruneRateLimits() {
        Instant cutoff = Instant.now().minus(rateLimit);
        lastRequest.values().removeIf(t -> t.isBefore(cutoff));
    }
}
