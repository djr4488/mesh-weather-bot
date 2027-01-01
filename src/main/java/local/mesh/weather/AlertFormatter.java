package local.mesh.weather;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Turns nearby alerts into one mesh-sized line, e.g.
 * "⚠ Tornado Warning til 8:54a, ~12mi NW; Svr Tstorm Warning til 9:15a, here. Near 78701 Austin TX".
 */
public final class AlertFormatter {

    private AlertFormatter() {
    }

    /**
     * @param alerts         nearby alerts, most important first
     * @param where          what the location was, e.g. "78701 Austin TX" or "your position ±2.9km"
     * @param approximate    true if the location is only roughly known (a zip centroid, a blurred position),
     *                       so distances get a "~"
     * @param includeWatches whether watches were asked for (only changes the "nothing found" wording)
     * @param radiusMiles    search radius, for the "nothing found" wording
     * @param maxBytes       mesh message limit in UTF-8 bytes
     * @param now            current time, to decide whether an end time needs a weekday
     */
    public static String format(List<NearbyAlert> alerts, String where, boolean approximate,
                                boolean includeWatches, int radiusMiles, int maxBytes, OffsetDateTime now) {
        if (alerts.isEmpty()) {
            return fit("No warnings" + (includeWatches ? " or watches" : "") + " within " + radiusMiles
                    + "mi of " + where + ".", maxBytes);
        }
        String suffix = ". Near " + where;
        // Several of the same event (river flood points, a line of storms) show as the nearest one plus a count.
        Map<String, List<NearbyAlert>> byEvent = new LinkedHashMap<>();
        for (NearbyAlert a : alerts) {
            byEvent.computeIfAbsent(a.alert().event(), e -> new ArrayList<>()).add(a);
        }
        List<String> items = new ArrayList<>();
        for (List<NearbyAlert> group : byEvent.values()) {
            String item = item(group.getFirst(), approximate, now);
            items.add(group.size() == 1 ? item : item + " (+" + (group.size() - 1) + " more)");
        }
        // Add items while the line still fits, leaving room for "+N more" and where it's for.
        StringBuilder line = new StringBuilder("⚠ ").append(items.getFirst());
        int shown = 1;
        for (; shown < items.size(); shown++) {
            String candidate = line + "; " + items.get(shown);
            int left = items.size() - shown - 1;
            String tail = (left > 0 ? " +" + left + " more" : "") + suffix;
            if (bytes(candidate + tail) > maxBytes) {
                break;
            }
            line.setLength(0);
            line.append(candidate);
        }
        int more = items.size() - shown;
        if (more > 0) {
            line.append(" +").append(more).append(" more");
        }
        if (bytes(line + suffix) <= maxBytes) {
            line.append(suffix);
        }
        return fit(line.toString(), maxBytes);
    }

    static String item(NearbyAlert a, boolean approximate, OffsetDateTime now) {
        StringBuilder s = new StringBuilder(shortEvent(a.alert().event()));
        if (a.alert().ends() != null) {
            s.append(" til ").append(when(a.alert().ends(), now));
        }
        s.append(", ");
        if (a.here()) {
            if (a.miles() == null) {
                s.append("your area");
            } else {
                s.append(approximate ? "~here" : "here");
            }
        } else if (a.miles() != null) {
            s.append(approximate ? "~" : "").append(Math.max(1, Math.round(a.miles()))).append("mi ")
                    .append(a.direction());
        } else {
            s.append("nearby ").append(a.direction());
        }
        return s.toString();
    }

    /** "Severe Thunderstorm Warning" is the long one; the rest are fine as the NWS writes them. */
    static String shortEvent(String event) {
        return event.replace("Severe Thunderstorm", "Svr Tstorm");
    }

    /** "8:54a", "9p", or "Wed 9p" when it ends on another day. Times stay in the issuing office's zone. */
    static String when(OffsetDateTime t, OffsetDateTime now) {
        int hour = t.getHour() % 12 == 0 ? 12 : t.getHour() % 12;
        String time = hour + (t.getMinute() == 0 ? "" : String.format(Locale.ROOT, ":%02d", t.getMinute()))
                + (t.getHour() < 12 ? "a" : "p");
        boolean sameDay = t.toLocalDate().equals(now.withOffsetSameInstant(t.getOffset()).toLocalDate());
        return sameDay ? time : t.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.US) + " " + time;
    }

    private static int bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8).length;
    }

    /** Last resort: cut on a character boundary so we never send more than the radio accepts. */
    private static String fit(String s, int maxBytes) {
        if (bytes(s) <= maxBytes) {
            return s;
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            String c = new String(Character.toChars(cp));
            if (bytes(out + c + "…") > maxBytes) {
                break;
            }
            out.append(c);
            i += Character.charCount(cp);
        }
        return out + "…";
    }
}
