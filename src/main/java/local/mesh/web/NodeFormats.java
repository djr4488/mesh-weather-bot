package local.mesh.web;

import io.quarkus.qute.TemplateExtension;
import local.mesh.radio.Node;

import java.util.Locale;

/** Display helpers for nodes in the Qute template, e.g. {@code {n.snrText}}. */
@TemplateExtension
public class NodeFormats {

    static String snrText(Node n) {
        return n.snr() == null ? "" : String.format(Locale.ROOT, "%.1f", n.snr());
    }

    static String hopsText(Node n) {
        return n.hopsAway() == null ? "" : n.hopsAway().toString();
    }

    static String batteryText(Node n) {
        Integer b = n.batteryLevel();
        if (b == null) {
            return "";
        }
        return b > 100 ? "powered" : b + "%";
    }

    static String hwText(Node n) {
        return "UNSET".equals(n.hwModel()) ? "" : n.hwModel();
    }

    static String roleText(Node n) {
        return n.hasUser() ? n.role() : "";
    }

    /**
     * Reported position as "lat, lon" to 4 decimals, plus how far off it may be when the owner shares it
     * approximately, e.g. "38.8628, -94.8044 ±2.9 km"; "N/A" if the node has not shared a position.
     */
    static String positionText(Node n) {
        if (!n.hasPosition()) {
            return "N/A";
        }
        String latLon = String.format(Locale.ROOT, "%.4f, %.4f", n.latitude(), n.longitude());
        Double acc = n.accuracyMeters();
        return acc == null ? latLon : latLon + " " + accuracyText(acc);
    }

    /** e.g. "±45 m", "±360 m", "±2.9 km", "±23 km". */
    static String accuracyText(double metres) {
        if (metres < 1000) {
            return "±" + (metres < 100 ? Math.round(metres) : Math.round(metres / 10) * 10) + " m";
        }
        double km = metres / 1000;
        return km < 10 ? String.format(Locale.ROOT, "±%.1f km", km) : "±" + Math.round(km) + " km";
    }

    static long lastHeardMillis(Node n) {
        return n.lastHeard() * 1000;
    }

    static String chUtilText(Node n) {
        return n.channelUtilization() == null ? "?" : String.format(Locale.ROOT, "%.1f%%", n.channelUtilization());
    }
}
