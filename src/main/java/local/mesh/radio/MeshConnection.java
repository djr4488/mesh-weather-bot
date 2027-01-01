package local.mesh.radio;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import org.meshtastic.proto.ChannelProtos.Channel;
import org.meshtastic.proto.ConfigProtos.Config.LoRaConfig.ModemPreset;
import org.meshtastic.proto.MeshProtos.Data;
import org.meshtastic.proto.MeshProtos.FromRadio;
import org.meshtastic.proto.MeshProtos.Heartbeat;
import org.meshtastic.proto.MeshProtos.MeshPacket;
import org.meshtastic.proto.MeshProtos.RouteDiscovery;
import org.meshtastic.proto.MeshProtos.Routing;
import org.meshtastic.proto.MeshProtos.ToRadio;
import org.meshtastic.proto.Portnums.PortNum;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * TCP client for the meshtasticd API (the same one the CLI and phone apps use on port 4403).
 *
 * <p>Wire format: every protobuf is framed as {@code 0x94 0xC3 <len-hi> <len-lo> <bytes>}.
 * We send {@code ToRadio} and receive {@code FromRadio}. The connection reconnects with
 * backoff if meshtasticd restarts.
 */
@ApplicationScoped
public class MeshConnection {

    public static final long BROADCAST = 0xFFFFFFFFL;

    private static final Logger LOG = Logger.getLogger(MeshConnection.class);
    private static final int START1 = 0x94;
    private static final int START2 = 0xC3;
    private static final int MAX_FRAME = 512;

    @ConfigProperty(name = "mesh.enabled", defaultValue = "true")
    boolean enabled;

    @ConfigProperty(name = "mesh.host", defaultValue = "localhost")
    String host;

    @ConfigProperty(name = "mesh.port", defaultValue = "4403")
    int port;

    @Inject
    Event<TextMessage> textMessages;

    @Inject
    Event<MeshStatus> statusEvents;

    @Inject
    Event<DeliveryUpdate> deliveries;

    @Inject
    Event<StatusNote> notes;

    @Inject
    NodeDb nodes;

    /** The firmware answers at most one traceroute per 30 s from us; asking faster just fails. */
    static final long TRACE_GAP_MS = 30_000;
    /** A traceroute with no reply or failure report by then is given up on. */
    static final long TRACE_TIMEOUT_MS = 90_000;

    private volatile boolean running;
    private volatile Thread reader;
    private volatile Socket socket;
    private volatile OutputStream out;
    private volatile long myNodeNum = -1;
    private volatile boolean connected;
    private volatile boolean ready;
    private volatile String presetName = "LongFast";
    private final Map<Integer, Channel> channels = new ConcurrentSkipListMap<>();
    /** Our traceroutes still waiting for an answer: packet id -> target and when we sent it. */
    private final Map<Long, PendingTrace> traces = new ConcurrentHashMap<>();
    private volatile long lastTraceAt;
    /** So a meshtasticd that stays down logs one line in the Status tab, not one per retry. */
    private volatile boolean failureNoted;

    private record PendingTrace(long to, long sentAt) {
    }

    void onStart(@Observes StartupEvent event) {
        if (!enabled) {
            LOG.info("Mesh connection disabled (mesh.enabled=false)");
            return;
        }
        running = true;
        reader = Thread.ofVirtual().name("mesh-reader").start(this::connectLoop);
    }

    void onStop(@Observes ShutdownEvent event) {
        running = false;
        closeSocket();
        Thread r = reader;
        if (r != null) {
            r.interrupt();
        }
    }

    /** Our own node number, or -1 until meshtasticd has told us. */
    public long myNodeNum() {
        return myNodeNum;
    }

    public MeshStatus status() {
        long me = myNodeNum;
        return new MeshStatus(connected, ready, me < 0 ? "" : Node.idOf(me));
    }

    /** True once connected and the node has sent its config, i.e. sending will work. */
    public boolean isReady() {
        return connected && ready;
    }

    /** Enabled channels on our node, primary first. */
    public List<ChannelInfo> channels() {
        List<ChannelInfo> list = new ArrayList<>();
        for (Channel c : channels.values()) {
            boolean primary = c.getRole() == Channel.Role.PRIMARY;
            String name = c.getSettings().getName();
            if (name.isBlank()) {
                name = primary ? presetName : "Channel " + c.getIndex();
            }
            list.add(new ChannelInfo(c.getIndex(), name, primary));
        }
        return list;
    }

    /** Send a text message to a node (or {@link #BROADCAST}) on the given channel index. */
    public void sendText(long to, int channel, String text, long replyToId) throws IOException {
        Data.Builder data = Data.newBuilder()
                .setPortnum(PortNum.TEXT_MESSAGE_APP)
                .setPayload(ByteString.copyFromUtf8(text));
        if (replyToId != 0) {
            data.setReplyId((int) replyToId);
        }
        int id = ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
        MeshPacket packet = MeshPacket.newBuilder()
                .setId(id)
                .setTo((int) to)
                .setChannel(channel)
                .setWantAck(true)
                .setDecoded(data)
                .build();
        send(ToRadio.newBuilder().setPacket(packet).build());
        // Let the rest of the app (message log, web page) see what we sent.
        textMessages.fireAsync(new TextMessage(myNodeNum, to, channel, text, id, Instant.now(),
                false, false, null, null, null));
    }

    /**
     * Ask a node for the route between us. The answer (or failure) shows up as a {@link StatusNote}.
     *
     * @throws IllegalStateException if the last traceroute was under 30 s ago
     */
    public void sendTraceroute(long to) throws IOException {
        long now = System.currentTimeMillis();
        long wait = lastTraceAt + TRACE_GAP_MS - now;
        if (wait > 0) {
            throw new IllegalStateException("The radio allows one traceroute every 30 s; try again in "
                    + (wait / 1000 + 1) + " s");
        }
        int id = ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
        MeshPacket packet = MeshPacket.newBuilder()
                .setId(id)
                .setTo((int) to)
                .setChannel(0)
                .setWantAck(true)
                .setDecoded(Data.newBuilder()
                        .setPortnum(PortNum.TRACEROUTE_APP)
                        .setPayload(RouteDiscovery.getDefaultInstance().toByteString())
                        .setWantResponse(true))
                .build();
        send(ToRadio.newBuilder().setPacket(packet).build());
        lastTraceAt = now;
        traces.put(Integer.toUnsignedLong(id), new PendingTrace(to, now));
        notes.fireAsync(StatusNote.now(StatusNote.TRACE, to, "traceroute", "sent, waiting for a reply…"));
    }

    @Scheduled(every = "15s", delayed = "15s")
    void expireTraces() {
        long cutoff = System.currentTimeMillis() - TRACE_TIMEOUT_MS;
        traces.entrySet().removeIf(e -> {
            if (e.getValue().sentAt() >= cutoff) {
                return false;
            }
            notes.fireAsync(StatusNote.now(StatusNote.TRACE, e.getValue().to(), "traceroute",
                    "no reply within " + TRACE_TIMEOUT_MS / 1000 + " s"));
            return true;
        });
    }

    /** meshtasticd drops idle API clients; a heartbeat keeps us connected. */
    @Scheduled(every = "${mesh.heartbeat-interval:300s}", delayed = "60s")
    void heartbeat() {
        if (out == null) {
            return;
        }
        try {
            send(ToRadio.newBuilder().setHeartbeat(Heartbeat.getDefaultInstance()).build());
        } catch (IOException e) {
            LOG.warnf("Heartbeat failed, reconnecting: %s", e.getMessage());
            closeSocket();
        }
    }

    private void connectLoop() {
        long backoffMs = 1_000;
        while (running) {
            long connectedAt = 0;
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(host, port), 5_000);
                s.setKeepAlive(true);
                socket = s;
                out = new BufferedOutputStream(s.getOutputStream());
                LOG.infof("Connected to meshtasticd at %s:%d", host, port);
                failureNoted = false;
                notes.fireAsync(StatusNote.now(StatusNote.CONNECTION, 0, "connection",
                        "connected to meshtasticd at " + host + ":" + port));
                channels.clear();
                ready = false;
                connected = true;
                fireStatus();
                // Ask for the node's config; the reply includes our own node number.
                send(ToRadio.newBuilder()
                        .setWantConfigId(ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE))
                        .build());
                connectedAt = System.currentTimeMillis();
                readFrames(new BufferedInputStream(s.getInputStream()));
            } catch (IOException e) {
                if (running) {
                    LOG.warnf("meshtasticd connection to %s:%d failed: %s", host, port, e.getMessage());
                    if (connected || !failureNoted) {
                        failureNoted = true;
                        notes.fireAsync(StatusNote.now(StatusNote.CONNECTION, 0, "connection",
                                (connected ? "lost: " : "can't connect: ") + e.getMessage()
                                        + " (retrying; if the CLI or a phone app is connected, it took the one API slot)"));
                    }
                }
            } finally {
                out = null;
                socket = null;
                boolean wasConnected = connected;
                connected = false;
                ready = false;
                if (wasConnected && running) {
                    fireStatus();
                }
            }
            if (!running) {
                return;
            }
            // Only start over at a short delay if the last connection was healthy for a while;
            // if meshtasticd keeps dropping us (e.g. another app took the API), back off instead.
            if (connectedAt != 0 && System.currentTimeMillis() - connectedAt > 60_000) {
                backoffMs = 1_000;
            }
            try {
                Thread.sleep(backoffMs);
            } catch (InterruptedException e) {
                return;
            }
            backoffMs = Math.min(backoffMs * 2, 60_000);
        }
    }

    private void readFrames(InputStream in) throws IOException {
        while (running) {
            if (readByte(in) != START1) {
                continue; // skip anything that is not a frame start (e.g. debug text)
            }
            if (readByte(in) != START2) {
                continue;
            }
            int len = (readByte(in) << 8) | readByte(in);
            if (len > MAX_FRAME) {
                LOG.debugf("Ignoring oversized frame (%d bytes), resyncing", len);
                continue;
            }
            byte[] body = in.readNBytes(len);
            if (body.length < len) {
                throw new EOFException("meshtasticd closed the connection");
            }
            try {
                handle(FromRadio.parseFrom(body));
            } catch (InvalidProtocolBufferException e) {
                LOG.debugf("Skipping unparseable frame: %s", e.getMessage());
            }
        }
    }

    private static int readByte(InputStream in) throws IOException {
        int b = in.read();
        if (b < 0) {
            throw new EOFException("meshtasticd closed the connection");
        }
        return b;
    }

    private void handle(FromRadio msg) {
        switch (msg.getPayloadVariantCase()) {
            case MY_INFO -> {
                myNodeNum = Integer.toUnsignedLong(msg.getMyInfo().getMyNodeNum());
                LOG.infof("Local node is !%08x", myNodeNum);
            }
            case CONFIG_COMPLETE_ID -> {
                ready = true;
                LOG.info("Node config received; listening for messages");
                notes.fireAsync(StatusNote.now(StatusNote.CONNECTION, 0, "connection",
                        "node config loaded: " + nodes.all().size() + " nodes known"));
                fireStatus();
            }
            case NODE_INFO -> nodes.update(msg.getNodeInfo());
            case CHANNEL -> {
                Channel c = msg.getChannel();
                if (c.getRole() == Channel.Role.DISABLED) {
                    channels.remove(c.getIndex());
                } else {
                    channels.put(c.getIndex(), c);
                }
            }
            case CONFIG -> {
                if (msg.getConfig().hasLora()) {
                    presetName = presetName(msg.getConfig().getLora().getModemPreset());
                }
            }
            case PACKET -> handlePacket(msg.getPacket());
            default -> { /* module config, metadata, queue status etc. are not needed */ }
        }
    }

    private void handlePacket(MeshPacket p) {
        nodes.onPacket(p);
        if (isDeliveryReport(p)) {
            handleDeliveryReport(p);
            return;
        }
        if (p.hasDecoded() && p.getDecoded().getPortnum() == PortNum.TRACEROUTE_APP) {
            handleTraceroute(p);
            return;
        }
        if (!p.hasDecoded() || p.getDecoded().getPortnum() != PortNum.TEXT_MESSAGE_APP) {
            PacketNotes.describe(p, myNodeNum, this::nameForNotes).ifPresent(notes::fireAsync);
            return;
        }
        long rxTime = Integer.toUnsignedLong(p.getRxTime());
        // The radio reports 0 for both when it has no reading, e.g. for packets that came via MQTT.
        boolean hasSignal = !p.getViaMqtt() && (p.getRxRssi() != 0 || p.getRxSnr() != 0f);
        TextMessage message = new TextMessage(
                Integer.toUnsignedLong(p.getFrom()),
                Integer.toUnsignedLong(p.getTo()),
                p.getChannel(),
                p.getDecoded().getPayload().toStringUtf8(),
                Integer.toUnsignedLong(p.getId()),
                rxTime == 0 ? Instant.now() : Instant.ofEpochSecond(rxTime),
                p.getPkiEncrypted(),
                p.getViaMqtt(),
                p.getHopStart() > 0 ? Integer.valueOf(Math.max(0, p.getHopStart() - p.getHopLimit())) : null,
                hasSignal ? Float.valueOf(p.getRxSnr()) : null,
                hasSignal && p.getRxRssi() != 0 ? Integer.valueOf(p.getRxRssi()) : null);
        // Async so a slow weather lookup never stalls the socket reader.
        textMessages.fireAsync(message);
    }

    /** A Routing packet addressed to us that answers one of our packets (ack, implicit ack or failure). */
    private boolean isDeliveryReport(MeshPacket p) {
        return p.hasDecoded()
                && p.getDecoded().getPortnum() == PortNum.ROUTING_APP
                && p.getDecoded().getRequestId() != 0
                && Integer.toUnsignedLong(p.getTo()) == myNodeNum;
    }

    private void handleDeliveryReport(MeshPacket p) {
        try {
            Routing routing = Routing.parseFrom(p.getDecoded().getPayload());
            if (routing.getVariantCase() != Routing.VariantCase.ERROR_REASON) {
                return; // a route reply, not about delivery
            }
            long requestId = Integer.toUnsignedLong(p.getDecoded().getRequestId());
            PendingTrace trace = traces.get(requestId);
            if (trace != null) {
                // Our traceroute: an ok ack only means it was passed on; the reply carries the route.
                if (routing.getErrorReason() != Routing.Error.NONE && traces.remove(requestId) != null) {
                    notes.fireAsync(StatusNote.now(StatusNote.TRACE, trace.to(), "traceroute",
                            "failed: " + traceFailure(routing.getErrorReason())));
                }
                return;
            }
            DeliveryUpdate update = new DeliveryUpdate(
                    Integer.toUnsignedLong(p.getDecoded().getRequestId()),
                    Integer.toUnsignedLong(p.getFrom()),
                    routing.getErrorReason().name());
            LOG.debugf("Delivery report for packet %d from %s: %s",
                    update.packetId(), Node.idOf(update.from()), update.error());
            deliveries.fireAsync(update);
        } catch (InvalidProtocolBufferException e) {
            LOG.debugf("Unreadable routing packet: %s", e.getMessage());
        }
    }

    /** A traceroute reply to one of ours, or another node tracing a route to us. */
    private void handleTraceroute(MeshPacket p) {
        long from = Integer.toUnsignedLong(p.getFrom());
        long requestId = Integer.toUnsignedLong(p.getDecoded().getRequestId());
        PendingTrace trace = requestId == 0 ? null : traces.remove(requestId);
        if (trace == null) {
            if (Integer.toUnsignedLong(p.getTo()) == myNodeNum && requestId == 0) {
                notes.fireAsync(new StatusNote(System.currentTimeMillis(), StatusNote.TRACE, from, "traceroute",
                        "traced a route to you (your node answered it)", PacketNotes.signal(p)));
            }
            return;
        }
        try {
            RouteDiscovery route = RouteDiscovery.parseFrom(p.getDecoded().getPayload());
            notes.fireAsync(new StatusNote(System.currentTimeMillis(), StatusNote.TRACE, trace.to(), "traceroute",
                    PacketNotes.route(route, myNodeNum, trace.to(), this::nameForNotes), PacketNotes.signal(p)));
        } catch (InvalidProtocolBufferException e) {
            notes.fireAsync(StatusNote.now(StatusNote.TRACE, trace.to(), "traceroute", "unreadable reply"));
        }
    }

    static String traceFailure(Routing.Error error) {
        return switch (error) {
            case MAX_RETRANSMIT -> "no acknowledgment after retries (the request or its answer was lost)";
            case NO_ROUTE -> "no route to that node";
            case TIMEOUT, NO_RESPONSE -> "timed out";
            case RATE_LIMIT_EXCEEDED -> "too many traceroutes, try later";
            case DUTY_CYCLE_LIMIT -> "radio is at its airtime limit, try later";
            default -> error.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        };
    }

    private String nameForNotes(long num) {
        return num == myNodeNum ? "you" : nodes.nameOf(num);
    }

    /** LONG_FAST -> LongFast, the name the apps show for a primary channel with no name. */
    static String presetName(ModemPreset preset) {
        if (preset == ModemPreset.UNRECOGNIZED) {
            return "Primary";
        }
        StringBuilder name = new StringBuilder();
        for (String part : preset.name().split("_")) {
            name.append(part.charAt(0)).append(part.substring(1).toLowerCase(Locale.ROOT));
        }
        return name.toString();
    }

    private void fireStatus() {
        statusEvents.fireAsync(status());
    }

    private synchronized void send(ToRadio message) throws IOException {
        OutputStream o = out;
        if (o == null) {
            throw new IOException("not connected to meshtasticd");
        }
        byte[] body = message.toByteArray();
        o.write(new byte[] {(byte) START1, (byte) START2, (byte) (body.length >> 8), (byte) body.length});
        o.write(body);
        o.flush();
    }

    private void closeSocket() {
        Socket s = socket;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
                // closing anyway
            }
        }
    }
}
