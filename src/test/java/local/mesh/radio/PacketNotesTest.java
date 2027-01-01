package local.mesh.radio;

import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;
import org.meshtastic.proto.MeshProtos.Data;
import org.meshtastic.proto.MeshProtos.MeshPacket;
import org.meshtastic.proto.MeshProtos.Position;
import org.meshtastic.proto.MeshProtos.RouteDiscovery;
import org.meshtastic.proto.Portnums.PortNum;
import org.meshtastic.proto.TelemetryProtos.DeviceMetrics;
import org.meshtastic.proto.TelemetryProtos.LocalStats;
import org.meshtastic.proto.TelemetryProtos.Telemetry;

import java.util.Map;
import java.util.function.LongFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PacketNotesTest {

    private static final long ME = 0x0a0b0c0dL;
    private static final long TARGET = 0x1234abcdL;
    private static final long RELAY_A = 0x11111111L;
    private static final long RELAY_B = 0x22222222L;
    private static final LongFunction<String> NAMES = n -> Map.of(
            ME, "you", TARGET, "Test Handheld", RELAY_A, "Relay A", RELAY_B, "Relay B")
            .getOrDefault(n, Node.idOf(n));

    @Test
    void routeBothWaysWithQuarterDbSnr() {
        RouteDiscovery r = RouteDiscovery.newBuilder()
                .addRoute((int) RELAY_A).addRoute((int) RELAY_B)
                .addSnrTowards(-55).addSnrTowards(27).addSnrTowards(23)
                .addSnrBack(-58)
                .build();
        assertEquals("there: you → Relay A (-13.75 dB) → Relay B (6.75 dB) → Test Handheld (5.75 dB)"
                        + " · back: Test Handheld → you (-14.50 dB)",
                PacketNotes.route(r, ME, TARGET, NAMES));
    }

    @Test
    void routeWithUnknownSnrAndNoReturnPath() {
        RouteDiscovery r = RouteDiscovery.newBuilder().addSnrTowards(PacketNotes.SNR_UNKNOWN).build();
        assertEquals("there: you → Test Handheld (?)", PacketNotes.route(r, ME, TARGET, NAMES));
    }

    @Test
    void deviceTelemetryFromAnotherNode() {
        Telemetry t = Telemetry.newBuilder().setDeviceMetrics(DeviceMetrics.newBuilder()
                .setBatteryLevel(94).setVoltage(3.981f).setChannelUtilization(7.52f)
                .setAirUtilTx(0.81f).setUptimeSeconds(90_000)).build();
        MeshPacket p = packet(TARGET, PortNum.TELEMETRY_APP, t.toByteString())
                .setHopStart(3).setHopLimit(3).setRxSnr(-12.0f).setRxRssi(-114).build();
        StatusNote note = PacketNotes.describe(p, ME, NAMES).orElseThrow();
        assertEquals(StatusNote.MESH, note.kind());
        assertEquals("telemetry", note.what());
        assertEquals("battery 94% · 3.98 V · channel use 7.5% · own airtime 0.81% · up 1d 1h", note.text());
        assertEquals("direct · SNR -12.0 dB · RSSI -114 dBm", note.signal());
    }

    @Test
    void ourRadioStatsShowNoiseFloorAndHaveNoSignal() {
        Telemetry t = Telemetry.newBuilder().setLocalStats(LocalStats.newBuilder()
                .setNumPacketsTx(42).setNumPacketsRx(1800).setNumPacketsRxBad(12).setNumRxDupe(300)
                .setChannelUtilization(6.2f).setAirUtilTx(0.1f).setNoiseFloor(-112)
                .setNumOnlineNodes(30).setNumTotalNodes(200)).build();
        StatusNote note = PacketNotes.describe(packet(ME, PortNum.TELEMETRY_APP, t.toByteString()).build(), ME, NAMES)
                .orElseThrow();
        assertEquals(StatusNote.MINE, note.kind());
        assertEquals("radio stats", note.what());
        assertTrue(note.text().contains("noise floor -112 dBm"), note.text());
        assertTrue(note.text().startsWith("sent 42 · received 1800 · bad 12 · duplicates 300"), note.text());
        assertEquals(null, note.signal());
    }

    @Test
    void blurredPositionShowsAccuracy() {
        Position pos = Position.newBuilder().setLatitudeI(407_500_000).setLongitudeI(-739_900_000)
                .setPrecisionBits(13).build();
        StatusNote note = PacketNotes.describe(packet(TARGET, PortNum.POSITION_APP, pos.toByteString()).build(),
                ME, NAMES).orElseThrow();
        assertEquals("40.7500, -73.9900 ±2.9 km", note.text());
    }

    @Test
    void otherPortsAreSkipped() {
        assertTrue(PacketNotes.describe(packet(TARGET, PortNum.STORE_FORWARD_APP, ByteString.EMPTY).build(), ME, NAMES)
                .isEmpty());
    }

    private static MeshPacket.Builder packet(long from, PortNum port, ByteString payload) {
        return MeshPacket.newBuilder().setFrom((int) from).setTo(-1)
                .setDecoded(Data.newBuilder().setPortnum(port).setPayload(payload));
    }
}
