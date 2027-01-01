package local.mesh.radio;

import com.google.protobuf.InvalidProtocolBufferException;
import org.meshtastic.proto.MeshProtos.MeshPacket;
import org.meshtastic.proto.MeshProtos.NeighborInfo;
import org.meshtastic.proto.MeshProtos.Position;
import org.meshtastic.proto.MeshProtos.RouteDiscovery;
import org.meshtastic.proto.MeshProtos.User;
import org.meshtastic.proto.TelemetryProtos.DeviceMetrics;
import org.meshtastic.proto.TelemetryProtos.EnvironmentMetrics;
import org.meshtastic.proto.TelemetryProtos.LocalStats;
import org.meshtastic.proto.TelemetryProtos.Telemetry;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.LongFunction;

/** Turns non-text packets (telemetry, positions, node info, traceroutes) into one readable line each. */
public final class PacketNotes {

    /** The firmware's marker for "no SNR recorded" in a traceroute (INT8_MIN). */
    static final int SNR_UNKNOWN = -128;

    private PacketNotes() {
    }

    /** A note for a packet we heard, or empty if it isn't one the Status tab shows. */
    public static Optional<StatusNote> describe(MeshPacket p, long myNodeNum, LongFunction<String> names) {
        if (!p.hasDecoded()) {
            return Optional.empty();
        }
        long from = Integer.toUnsignedLong(p.getFrom());
        String kind = from == myNodeNum ? StatusNote.MINE : StatusNote.MESH;
        try {
            Optional<String[]> line = switch (p.getDecoded().getPortnum()) {
                case TELEMETRY_APP -> telemetry(Telemetry.parseFrom(p.getDecoded().getPayload()));
                case POSITION_APP -> position(Position.parseFrom(p.getDecoded().getPayload()));
                case NODEINFO_APP -> Optional.of(new String[] {"node info", user(User.parseFrom(p.getDecoded().getPayload()))});
                case NEIGHBORINFO_APP -> Optional.of(new String[] {"neighbors",
                        neighbors(NeighborInfo.parseFrom(p.getDecoded().getPayload()), names)});
                default -> Optional.empty();
            };
            long time = Integer.toUnsignedLong(p.getRxTime()) * 1000;
            return line.map(l -> new StatusNote(time == 0 ? System.currentTimeMillis() : time,
                    kind, from, l[0], l[1], from == myNodeNum ? null : signal(p)));
        } catch (InvalidProtocolBufferException e) {
            return Optional.empty();
        }
    }

    static Optional<String[]> telemetry(Telemetry t) {
        return switch (t.getVariantCase()) {
            case DEVICE_METRICS -> Optional.of(new String[] {"telemetry", device(t.getDeviceMetrics())});
            case ENVIRONMENT_METRICS -> Optional.of(new String[] {"environment", environment(t.getEnvironmentMetrics())});
            case LOCAL_STATS -> Optional.of(new String[] {"radio stats", localStats(t.getLocalStats())});
            default -> Optional.empty();
        };
    }

    static String device(DeviceMetrics m) {
        List<String> parts = new ArrayList<>();
        if (m.hasBatteryLevel()) {
            parts.add(m.getBatteryLevel() > 100 ? "powered" : "battery " + m.getBatteryLevel() + "%");
        }
        if (m.hasVoltage() && m.getVoltage() > 0) {
            parts.add(String.format(Locale.ROOT, "%.2f V", m.getVoltage()));
        }
        if (m.hasChannelUtilization()) {
            parts.add(String.format(Locale.ROOT, "channel use %.1f%%", m.getChannelUtilization()));
        }
        if (m.hasAirUtilTx()) {
            parts.add(String.format(Locale.ROOT, "own airtime %.2f%%", m.getAirUtilTx()));
        }
        if (m.hasUptimeSeconds()) {
            parts.add("up " + duration(m.getUptimeSeconds()));
        }
        return parts.isEmpty() ? "no readings" : String.join(" · ", parts);
    }

    static String environment(EnvironmentMetrics m) {
        List<String> parts = new ArrayList<>();
        if (m.hasTemperature()) {
            parts.add(String.format(Locale.ROOT, "%.1f °C", m.getTemperature()));
        }
        if (m.hasRelativeHumidity()) {
            parts.add(String.format(Locale.ROOT, "%.0f%% humidity", m.getRelativeHumidity()));
        }
        if (m.hasBarometricPressure()) {
            parts.add(String.format(Locale.ROOT, "%.0f hPa", m.getBarometricPressure()));
        }
        return parts.isEmpty() ? "no readings" : String.join(" · ", parts);
    }

    /** What our node counts about its own radio since it started; the most useful numbers for diagnostics. */
    static String localStats(LocalStats s) {
        List<String> parts = new ArrayList<>();
        parts.add("sent " + s.getNumPacketsTx());
        parts.add("received " + s.getNumPacketsRx());
        parts.add("bad " + s.getNumPacketsRxBad());
        parts.add("duplicates " + s.getNumRxDupe());
        if (s.getNumTxRelay() > 0 || s.getNumTxRelayCanceled() > 0) {
            parts.add("relayed " + s.getNumTxRelay());
        }
        if (s.getNumTxDropped() > 0) {
            parts.add("dropped " + s.getNumTxDropped());
        }
        parts.add(String.format(Locale.ROOT, "channel use %.1f%%", s.getChannelUtilization()));
        parts.add(String.format(Locale.ROOT, "own airtime %.2f%%", s.getAirUtilTx()));
        if (s.getNoiseFloor() != 0) {
            parts.add("noise floor " + s.getNoiseFloor() + " dBm");
        }
        parts.add(s.getNumOnlineNodes() + " of " + s.getNumTotalNodes() + " nodes online");
        return String.join(" · ", parts);
    }

    static Optional<String[]> position(Position pos) {
        if (!pos.hasLatitudeI() || !pos.hasLongitudeI() || (pos.getLatitudeI() == 0 && pos.getLongitudeI() == 0)) {
            return Optional.empty();
        }
        StringBuilder text = new StringBuilder(String.format(Locale.ROOT, "%.4f, %.4f",
                pos.getLatitudeI() * 1e-7, pos.getLongitudeI() * 1e-7));
        Double accuracy = Node.accuracyMeters(pos.getPrecisionBits());
        if (accuracy != null) {
            text.append(accuracy >= 1000
                    ? String.format(Locale.ROOT, " ±%.1f km", accuracy / 1000)
                    : String.format(Locale.ROOT, " ±%.0f m", accuracy));
        }
        if (pos.hasAltitude()) {
            text.append(" · ").append(pos.getAltitude()).append(" m altitude");
        }
        if (pos.getSatsInView() > 0) {
            text.append(" · ").append(pos.getSatsInView()).append(" satellites");
        }
        return Optional.of(new String[] {"position", text.toString()});
    }

    static String user(User u) {
        StringBuilder text = new StringBuilder(u.getLongName());
        if (!u.getShortName().isBlank()) {
            text.append(" (").append(u.getShortName()).append(')');
        }
        text.append(" · ").append(u.getHwModel().name()).append(" · ").append(u.getRole().name());
        if (u.getPublicKey().isEmpty()) {
            text.append(" · no public key");
        }
        return text.toString();
    }

    static String neighbors(NeighborInfo info, LongFunction<String> names) {
        if (info.getNeighborsCount() == 0) {
            return "hears no other nodes directly";
        }
        List<String> parts = new ArrayList<>();
        info.getNeighborsList().forEach(n -> parts.add(String.format(Locale.ROOT, "%s %.1f dB",
                names.apply(Integer.toUnsignedLong(n.getNodeId())), n.getSnr())));
        return "hears " + String.join(", ", parts);
    }

    /**
     * A traceroute reply as two lines' worth of text: the way there and the way back, with the SNR each
     * hop was received at. The firmware sends SNR in quarter-dB steps.
     */
    public static String route(RouteDiscovery r, long me, long target, LongFunction<String> names) {
        StringBuilder text = new StringBuilder("there: ");
        appendPath(text, me, r.getRouteList(), r.getSnrTowardsList(), target, names);
        if (r.getSnrBackCount() > 0) {
            text.append(" · back: ");
            appendPath(text, target, r.getRouteBackList(), r.getSnrBackList(), me, names);
        }
        return text.toString();
    }

    private static void appendPath(StringBuilder text, long start, List<Integer> hops, List<Integer> snrs,
                                   long end, LongFunction<String> names) {
        List<Long> path = new ArrayList<>();
        path.add(start);
        hops.forEach(h -> path.add(Integer.toUnsignedLong(h)));
        path.add(end);
        text.append(names.apply(start));
        for (int i = 1; i < path.size(); i++) {
            text.append(" → ").append(names.apply(path.get(i)));
            int snr = i - 1 < snrs.size() ? snrs.get(i - 1) : SNR_UNKNOWN;
            text.append(snr == SNR_UNKNOWN ? " (?)" : String.format(Locale.ROOT, " (%.2f dB)", snr / 4.0));
        }
    }

    /** Same wording as the message list: "direct · SNR -12.0 dB · RSSI -114 dBm". */
    static String signal(MeshPacket p) {
        if (p.getViaMqtt()) {
            return "via MQTT";
        }
        List<String> parts = new ArrayList<>();
        Integer hops = p.getHopStart() > 0 ? Math.max(0, p.getHopStart() - p.getHopLimit()) : null;
        if (hops != null) {
            parts.add(hops == 0 ? "direct" : hops + (hops == 1 ? " hop" : " hops"));
        }
        String lastLeg = hops != null && hops > 0 ? "last leg " : "";
        if (p.getRxSnr() != 0 || p.getRxRssi() != 0) {
            parts.add(String.format(Locale.ROOT, "%sSNR %.1f dB", lastLeg, p.getRxSnr()));
            if (p.getRxRssi() != 0) {
                parts.add("RSSI " + p.getRxRssi() + " dBm");
            }
        }
        return parts.isEmpty() ? null : String.join(" · ", parts);
    }

    static String duration(int seconds) {
        if (seconds < 3600) {
            return (seconds / 60) + "m";
        }
        if (seconds < 86400) {
            return (seconds / 3600) + "h " + (seconds % 3600 / 60) + "m";
        }
        return (seconds / 86400) + "d " + (seconds % 86400 / 3600) + "h";
    }
}
