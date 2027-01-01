package local.mesh.bot;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A parsed "alerts" DM:
 * <pre>
 *   alerts                 warnings near the sender's node position
 *   alerts loc             same
 *   alerts zip 78701       warnings near that zip ("alerts 78701" works too)
 *   alerts all [loc|zip …] warnings and watches
 *   alerts help            usage
 * </pre>
 *
 * @param help    asked for help, or sent something we didn't understand
 * @param all     include watches
 * @param zip     5-digit zip, or null to use the sender's node position
 */
record AlertsCommand(boolean help, boolean all, String zip) {

    private static final Pattern COMMAND = Pattern.compile("^\\s*alerts?\\b(.*)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern ZIP = Pattern.compile("\\d{5}");

    /** Empty if the text isn't an alerts command at all. */
    static Optional<AlertsCommand> parse(String text) {
        Matcher m = COMMAND.matcher(text);
        if (!m.matches()) {
            return Optional.empty();
        }
        List<String> words = Arrays.stream(m.group(1).trim().toLowerCase(Locale.ROOT).split("\\s+"))
                .filter(w -> !w.isEmpty())
                .toList();
        boolean all = !words.isEmpty() && words.getFirst().equals("all");
        List<String> rest = all ? words.subList(1, words.size()) : words;

        if (rest.isEmpty() || rest.equals(List.of("loc"))) {
            return Optional.of(new AlertsCommand(false, all, null));
        }
        if (rest.size() == 2 && rest.get(0).equals("zip") && ZIP.matcher(rest.get(1)).matches()) {
            return Optional.of(new AlertsCommand(false, all, rest.get(1)));
        }
        if (rest.size() == 1 && ZIP.matcher(rest.getFirst()).matches()) {
            return Optional.of(new AlertsCommand(false, all, rest.getFirst()));
        }
        return Optional.of(new AlertsCommand(true, false, null)); // "help", or anything we don't understand
    }

    static String help(int radiusMiles) {
        return "alerts [all] [zip <zip>|loc] - NWS warnings within " + radiusMiles
                + "mi. all = add watches. loc = your node's position. e.g. alerts zip 78701, alerts all loc";
    }
}
