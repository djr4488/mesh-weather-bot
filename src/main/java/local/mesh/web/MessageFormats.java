package local.mesh.web;

import io.quarkus.qute.TemplateExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Display helpers for messages in the Qute template, e.g. {@code {m.signalText}}. Mirrored in app.js. */
@TemplateExtension
public class MessageFormats {

    /**
     * How a received message reached us, e.g. "direct · SNR 5.8 dB · RSSI -46 dBm" or
     * "3 hops · last leg SNR -12.0 dB · RSSI -118 dBm". For relayed messages the signal is from the last
     * relay, not the sender. Empty for messages we sent.
     */
    static String signalText(MessageView m) {
        if (m.outgoing()) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        if (m.hops() != null) {
            parts.add(m.hops() == 0 ? "direct" : m.hops() + (m.hops() == 1 ? " hop" : " hops"));
        }
        String lastLeg = m.hops() != null && m.hops() > 0 ? "last leg " : "";
        if (m.snr() != null) {
            parts.add(lastLeg + String.format(Locale.ROOT, "SNR %.1f dB", m.snr()));
            lastLeg = "";
        }
        if (m.rssi() != null) {
            parts.add(lastLeg + "RSSI " + m.rssi() + " dBm");
        }
        return String.join(" · ", parts);
    }
}
