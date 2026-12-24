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

    static long lastHeardMillis(Node n) {
        return n.lastHeard() * 1000;
    }

    static String chUtilText(Node n) {
        return n.channelUtilization() == null ? "?" : String.format(Locale.ROOT, "%.1f%%", n.channelUtilization());
    }
}
