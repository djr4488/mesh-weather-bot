package local.mesh.radio;

import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;
import org.meshtastic.proto.ConfigProtos.Config.DeviceConfig.Role;
import org.meshtastic.proto.ConfigProtos.Config.LoRaConfig.ModemPreset;
import org.meshtastic.proto.MeshProtos.Data;
import org.meshtastic.proto.MeshProtos.HardwareModel;
import org.meshtastic.proto.MeshProtos.MeshPacket;
import org.meshtastic.proto.MeshProtos.NodeInfo;
import org.meshtastic.proto.MeshProtos.Position;
import org.meshtastic.proto.MeshProtos.User;
import org.meshtastic.proto.Portnums.PortNum;
import org.meshtastic.proto.TelemetryProtos.DeviceMetrics;
import org.meshtastic.proto.TelemetryProtos.Telemetry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NodeDbTest {

    private static final int HANDHELD = 0x1234abcd;

    @Test
    void nodeInfoFromConnect() {
        NodeDb db = new NodeDb();
        db.update(NodeInfo.newBuilder()
                .setNum(HANDHELD)
                .setUser(User.newBuilder().setLongName("Test Handheld").setShortName("TstH")
                        .setHwModel(HardwareModel.T_DECK).setRole(Role.CLIENT)
                        .setPublicKey(ByteString.copyFrom(new byte[32])))
                .setPosition(Position.newBuilder().setLatitudeI(407500000).setLongitudeI(-739900000))
                .setSnr(-11f)
                .setLastHeard(1_766_000_000)
                .setHopsAway(0)
                .build());

        Node n = db.get(Integer.toUnsignedLong(HANDHELD)).orElseThrow();
        assertEquals("!1234abcd", n.id());
        assertEquals("Test Handheld", n.name());
        assertEquals("T_DECK", n.hwModel());
        assertTrue(n.hasPublicKey());
        assertEquals(40.75, n.latitude(), 1e-6);
        assertEquals(-73.99, n.longitude(), 1e-6);
        assertEquals(-11f, n.snr());
        assertEquals(0, n.hopsAway());
    }

    @Test
    void packetsFillInUnknownNode() {
        NodeDb db = new NodeDb();
        long num = 0x0a0b0c0dL;

        db.onPacket(packet((int) num, PortNum.POSITION_APP,
                Position.newBuilder().setLatitudeI(407600000).setLongitudeI(-739800000).setAltitude(300).build().toByteString(),
                3, 1, -13.5f));
        Node n = db.get(num).orElseThrow();
        assertEquals("Meshtastic 0c0d", n.name());
        assertFalse(n.hasUser());
        assertEquals(2, n.hopsAway());
        assertEquals(300, n.altitude());
        assertTrue(n.hasPosition());

        db.onPacket(packet((int) num, PortNum.NODEINFO_APP,
                User.newBuilder().setLongName("Neighbor").setHwModel(HardwareModel.HELTEC_V3).build().toByteString(),
                3, 3, -9f));
        db.onPacket(packet((int) num, PortNum.TELEMETRY_APP,
                Telemetry.newBuilder().setDeviceMetrics(DeviceMetrics.newBuilder()
                        .setBatteryLevel(101).setChannelUtilization(4.5f)).build().toByteString(),
                3, 3, -9f));
        n = db.get(num).orElseThrow();
        assertEquals("Neighbor", n.name());
        assertEquals(0, n.hopsAway());
        assertEquals(101, n.batteryLevel());
        assertEquals(4.5f, n.channelUtilization());
        assertFalse(n.hasPublicKey());
    }

    @Test
    void zeroPositionIsIgnored() {
        NodeDb db = new NodeDb();
        db.onPacket(packet(HANDHELD, PortNum.POSITION_APP,
                Position.newBuilder().setLatitudeI(0).setLongitudeI(0).build().toByteString(), 0, 0, 0f));
        Node n = db.get(Integer.toUnsignedLong(HANDHELD)).orElseThrow();
        assertNull(n.latitude());
        assertNull(n.hopsAway()); // hop_start 0 = old firmware, unknown
        assertNull(n.snr());
    }

    @Test
    void presetNames() {
        assertEquals("LongFast", MeshConnection.presetName(ModemPreset.LONG_FAST));
        assertEquals("MediumSlow", MeshConnection.presetName(ModemPreset.MEDIUM_SLOW));
    }

    @Test
    void nodeIds() {
        assertEquals(0x1234abcdL, Node.numOf("!1234abcd"));
        assertEquals(0xffffffffL, Node.numOf("ffffffff"));
        assertEquals("!0000000a", Node.idOf(10));
    }

    @Test
    void positionPrecision() {
        NodeDb db = new NodeDb();
        Position blurred = Position.newBuilder().setLatitudeI(407500000).setLongitudeI(-739900000)
                .setPrecisionBits(13).build();
        db.onPacket(packet(0x0a0b0c0d, PortNum.POSITION_APP, blurred.toByteString(), 3, 3, 1f));
        Node n = db.get(0x0a0b0c0d).orElseThrow();
        assertEquals(13, n.precisionBits());
        assertEquals(2918, n.accuracyMeters(), 1); // the apps call this "2.9 km"

        // The radio's stored node list drops precision_bits; it is read back from the blurred coordinates.
        db.update(NodeInfo.newBuilder().setNum(HANDHELD)
                .setPosition(Position.newBuilder()
                        .setLatitudeI(blur(407512345, 13)).setLongitudeI(blur(-739954321, 13)))
                .build());
        assertEquals(13, db.get(Integer.toUnsignedLong(HANDHELD)).orElseThrow().precisionBits());
        db.update(NodeInfo.newBuilder().setNum(HANDHELD)
                .setPosition(Position.newBuilder().setLatitudeI(407512345).setLongitudeI(-739954321))
                .build());
        assertEquals(32, db.get(Integer.toUnsignedLong(HANDHELD)).orElseThrow().precisionBits());

        assertEquals(45.6, Node.accuracyMeters(19), 0.1);
        assertNull(Node.accuracyMeters(32), "exact");
        assertNull(Node.accuracyMeters(0), "unknown (older firmware)");
        assertNull(Node.accuracyMeters(null));
    }

    /** What the firmware does to a coordinate when the owner shares only {@code bits} bits of it. */
    private static int blur(int coordinateI, int bits) {
        return (coordinateI & (0xFFFFFFFF << (32 - bits))) + (1 << (31 - bits));
    }

    private static MeshPacket packet(int from, PortNum port, ByteString payload, int hopStart, int hopLimit, float snr) {
        return MeshPacket.newBuilder()
                .setFrom(from)
                .setTo(-1)
                .setRxSnr(snr)
                .setHopStart(hopStart)
                .setHopLimit(hopLimit)
                .setDecoded(Data.newBuilder().setPortnum(port).setPayload(payload))
                .build();
    }
}
