package local.mesh.radio;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import org.meshtastic.proto.MeshProtos.MeshPacket;
import org.meshtastic.proto.MeshProtos.NodeInfo;
import org.meshtastic.proto.MeshProtos.Position;
import org.meshtastic.proto.MeshProtos.User;
import org.meshtastic.proto.TelemetryProtos.DeviceMetrics;
import org.meshtastic.proto.TelemetryProtos.Telemetry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The nodes our node knows about. Filled from the node list meshtasticd sends when we connect,
 * then kept current from the packets we hear (positions, node info, telemetry).
 */
@ApplicationScoped
public class NodeDb {

    @Inject
    Event<NodeUpdated> events;

    private final Map<Long, Entry> entries = new HashMap<>();

    /** All nodes, most recently heard first. */
    public synchronized List<Node> all() {
        List<Node> nodes = new ArrayList<>(entries.size());
        entries.values().forEach(e -> nodes.add(e.snapshot()));
        nodes.sort(Comparator.comparingLong(Node::lastHeard).reversed().thenComparing(Node::name));
        return nodes;
    }

    public synchronized Optional<Node> get(long num) {
        Entry e = entries.get(num);
        return e == null ? Optional.empty() : Optional.of(e.snapshot());
    }

    /** Display name for a node number, falling back to "Meshtastic xxxx" like the apps do. */
    public String nameOf(long num) {
        return get(num).map(Node::name).orElseGet(() -> Entry.defaultName(num));
    }

    /** A full NodeInfo record, as sent in the node list when we connect. */
    public void update(NodeInfo info) {
        Node node;
        synchronized (this) {
            Entry e = entry(Integer.toUnsignedLong(info.getNum()));
            if (info.hasUser()) {
                e.apply(info.getUser());
            }
            if (info.hasPosition()) {
                e.apply(info.getPosition());
            }
            if (info.hasDeviceMetrics()) {
                e.apply(info.getDeviceMetrics());
            }
            e.snr = info.getSnr() == 0 ? e.snr : Float.valueOf(info.getSnr());
            e.lastHeard = Math.max(e.lastHeard, Integer.toUnsignedLong(info.getLastHeard()));
            e.hopsAway = info.hasHopsAway() ? Integer.valueOf(info.getHopsAway()) : e.hopsAway;
            e.viaMqtt = info.getViaMqtt();
            e.favorite = info.getIsFavorite();
            node = e.snapshot();
        }
        fire(node);
    }

    /** Any packet we hear tells us the sender is alive; some also carry its position, user or metrics. */
    public void onPacket(MeshPacket p) {
        long from = Integer.toUnsignedLong(p.getFrom());
        if (from == 0) {
            return;
        }
        Node node;
        synchronized (this) {
            Entry e = entry(from);
            long rxTime = Integer.toUnsignedLong(p.getRxTime());
            e.lastHeard = rxTime != 0 ? rxTime : System.currentTimeMillis() / 1000;
            if (p.getRxSnr() != 0) {
                e.snr = p.getRxSnr();
            }
            e.viaMqtt = p.getViaMqtt();
            if (p.getHopStart() > 0) {
                e.hopsAway = Math.max(0, p.getHopStart() - p.getHopLimit());
            }
            if (p.hasDecoded()) {
                applyPayload(e, p);
            }
            node = e.snapshot();
        }
        fire(node);
    }

    private static void applyPayload(Entry e, MeshPacket p) {
        ByteString payload = p.getDecoded().getPayload();
        try {
            switch (p.getDecoded().getPortnum()) {
                case NODEINFO_APP -> e.apply(User.parseFrom(payload));
                case POSITION_APP -> e.apply(Position.parseFrom(payload));
                case TELEMETRY_APP -> {
                    Telemetry t = Telemetry.parseFrom(payload);
                    if (t.hasDeviceMetrics()) {
                        e.apply(t.getDeviceMetrics());
                    }
                }
                default -> { /* nothing node-related */ }
            }
        } catch (InvalidProtocolBufferException ignored) {
            // a malformed payload only means we learn less about this node
        }
    }

    private Entry entry(long num) {
        return entries.computeIfAbsent(num, Entry::new);
    }

    private void fire(Node node) {
        if (events != null) {
            events.fireAsync(new NodeUpdated(node));
        }
    }

    /** Mutable per-node state; only touched while holding the NodeDb lock. */
    private static final class Entry {
        final long num;
        String longName = "";
        String shortName = "";
        String hwModel = "";
        String role = "";
        boolean hasUser;
        boolean hasPublicKey;
        Double latitude;
        Double longitude;
        Integer altitude;
        Integer precisionBits;
        Float snr;
        long lastHeard;
        Integer hopsAway;
        Integer batteryLevel;
        Float channelUtilization;
        Float airUtilTx;
        boolean viaMqtt;
        boolean favorite;

        Entry(long num) {
            this.num = num;
        }

        static String defaultName(long num) {
            return "Meshtastic " + Node.idOf(num).substring(5);
        }

        void apply(User u) {
            longName = u.getLongName();
            shortName = u.getShortName();
            hwModel = u.getHwModel().name();
            role = u.getRole().name();
            hasPublicKey = !u.getPublicKey().isEmpty();
            hasUser = true;
        }

        void apply(Position pos) {
            if (!pos.hasLatitudeI() || !pos.hasLongitudeI()) {
                return;
            }
            if (pos.getLatitudeI() == 0 && pos.getLongitudeI() == 0) {
                return; // "no fix" placeholder
            }
            latitude = pos.getLatitudeI() * 1e-7;
            longitude = pos.getLongitudeI() * 1e-7;
            precisionBits = pos.getPrecisionBits() != 0
                    ? pos.getPrecisionBits()
                    : inferPrecisionBits(pos.getLatitudeI(), pos.getLongitudeI());
            if (pos.hasAltitude()) {
                altitude = pos.getAltitude();
            }
        }

        /**
         * Positions from the radio's stored node list come without precision_bits, but a blurred position
         * still shows it: the firmware keeps the top {@code bits} bits of each coordinate and then adds
         * {@code 1 << (31 - bits)} to land in the middle of the grid square, so both coordinates end in a
         * single 1 bit followed by {@code 31 - bits} zeros. Exact coordinates have no such pattern (two
         * random values sharing 8+ trailing zeros is a 1-in-65,000 chance), so those count as exact.
         */
        static Integer inferPrecisionBits(int latitudeI, int longitudeI) {
            int zeros = Integer.numberOfTrailingZeros(latitudeI);
            if (zeros >= 8 && zeros < 31 && zeros == Integer.numberOfTrailingZeros(longitudeI)) {
                return 31 - zeros;
            }
            return 32;
        }

        void apply(DeviceMetrics m) {
            if (m.hasBatteryLevel()) {
                batteryLevel = m.getBatteryLevel();
            }
            if (m.hasChannelUtilization()) {
                channelUtilization = m.getChannelUtilization();
            }
            if (m.hasAirUtilTx()) {
                airUtilTx = m.getAirUtilTx();
            }
        }

        Node snapshot() {
            String name = longName.isBlank() ? defaultName(num) : longName;
            return new Node(num, Node.idOf(num), name, shortName, hwModel, role, hasUser, hasPublicKey,
                    latitude, longitude, altitude, precisionBits, snr, lastHeard, hopsAway, batteryLevel,
                    channelUtilization, airUtilTx, viaMqtt, favorite);
        }
    }
}
