package local.mesh.web;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;
import local.mesh.radio.ChannelInfo;
import local.mesh.radio.DeliveryUpdate;
import local.mesh.radio.MeshConnection;
import local.mesh.radio.Node;
import local.mesh.radio.NodeDb;
import local.mesh.radio.TextMessage;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static local.mesh.web.MessageView.DELIVERED;
import static local.mesh.web.MessageView.FAILED;
import static local.mesh.web.MessageView.RELAYED;
import static local.mesh.web.MessageView.SENDING;
import static local.mesh.web.MessageView.UNCONFIRMED;

/** The most recent text messages (received and sent), kept in memory for the web page. */
@ApplicationScoped
public class MessageLog {

    /** The radio retries a few times and then reports failure; past this we stop waiting. */
    static final Duration GIVE_UP_AFTER = Duration.ofMinutes(5);

    @Inject
    NodeDb nodes;

    @Inject
    MeshConnection mesh;

    @Inject
    LiveEvents live;

    @Inject
    ObjectMapper mapper;

    @ConfigProperty(name = "web.history-size", defaultValue = "500")
    int capacity;

    /** Where messages are kept between restarts; unset means memory only. */
    @ConfigProperty(name = "web.history-file")
    Optional<Path> historyFile;

    /** How long saved messages are kept. */
    @ConfigProperty(name = "web.history-keep", defaultValue = "48h")
    Duration historyKeep;

    private MessageStore store;
    /** True when there are changes the file doesn't have yet. */
    private boolean dirty;

    private final List<MessageView> items = new ArrayList<>();
    /** Reports that arrived before their message was logged (both events are async), by packet id. */
    private final Map<Long, DeliveryUpdate> early = new LinkedHashMap<>();

    void onStart(@Observes StartupEvent ev) {
        historyFile.ifPresent(f -> {
            store = new MessageStore(f, historyKeep, mapper);
            List<MessageView> saved = store.load(System.currentTimeMillis());
            synchronized (this) {
                items.addAll(0, saved);
                trim();
            }
        });
    }

    void onStop(@Observes ShutdownEvent ev) {
        saveIfChanged();
    }

    /** Saving at most every 30 s keeps SD-card writes down; at worst the last 30 s are lost in a crash. */
    @Scheduled(every = "30s", delayed = "30s")
    void saveIfChanged() {
        if (store == null) {
            return;
        }
        List<MessageView> snapshot;
        synchronized (this) {
            if (!dirty) {
                return;
            }
            snapshot = List.copyOf(items);
            dirty = false;
        }
        store.save(snapshot, System.currentTimeMillis());
    }

    void onText(@ObservesAsync TextMessage msg) {
        add(toView(msg));
    }

    void onDelivery(@ObservesAsync DeliveryUpdate update) {
        MessageView changed;
        synchronized (this) {
            int i = indexOfOutgoing(update.packetId());
            if (i < 0) {
                early.put(update.packetId(), update);
                while (early.size() > 50) {
                    early.remove(early.keySet().iterator().next());
                }
                return;
            }
            MessageView before = items.get(i);
            changed = apply(before, update, mesh.myNodeNum());
            if (changed.equals(before)) {
                return;
            }
            items.set(i, changed);
            dirty = true;
        }
        live.send("delivery", DeliveryEvent.of(changed));
    }

    /** Oldest first. */
    public synchronized List<MessageView> recent() {
        return List.copyOf(items);
    }

    void add(MessageView view) {
        synchronized (this) {
            if (isDuplicate(view)) {
                return;
            }
            if (view.outgoing()) {
                DeliveryUpdate waiting = early.remove(view.id());
                if (waiting != null) {
                    view = apply(view, waiting, mesh.myNodeNum());
                }
            }
            items.add(view);
            trim();
            dirty = true;
        }
        live.send("msg", view);
    }

    /** Messages still "sending" after {@link #GIVE_UP_AFTER} never got an answer from the radio. */
    @Scheduled(every = "60s", delayed = "60s")
    void expireUnanswered() {
        long cutoff = System.currentTimeMillis() - GIVE_UP_AFTER.toMillis();
        List<MessageView> changed = new ArrayList<>();
        synchronized (this) {
            for (int i = 0; i < items.size(); i++) {
                MessageView m = items.get(i);
                if (SENDING.equals(m.delivery()) && m.time() < cutoff) {
                    MessageView done = m.withDelivery(UNCONFIRMED, "the radio never reported back");
                    items.set(i, done);
                    changed.add(done);
                    dirty = true;
                }
            }
        }
        changed.forEach(m -> live.send("delivery", DeliveryEvent.of(m)));
    }

    /**
     * What a delivery report means for a message we sent.
     * <ul>
     *   <li>From the recipient with no error: delivered (only DMs get these).</li>
     *   <li>From our own node or a relay with no error: our node heard the packet rebroadcast.</li>
     *   <li>An error: failed, unless something better already happened (a late failure after a relay
     *       or delivery doesn't undo it).</li>
     * </ul>
     */
    static MessageView apply(MessageView m, DeliveryUpdate u, long myNodeNum) {
        String status = m.delivery();
        if (DELIVERED.equals(status)) {
            return m;
        }
        if (u.ok()) {
            boolean fromRecipient = m.direct() && m.toId().equals(Node.idOf(u.from())) && u.from() != myNodeNum;
            return m.withDelivery(fromRecipient ? DELIVERED : RELAYED, null);
        }
        if (RELAYED.equals(status) && !m.direct()) {
            return m; // for a channel message, being relayed is all the confirmation there is
        }
        return m.withDelivery(FAILED, failureText(u.error(), m.direct()));
    }

    static String failureText(String error, boolean direct) {
        return switch (error) {
            case "MAX_RETRANSMIT" -> direct ? "no acknowledgment after retries" : "no relay heard";
            case "NO_ROUTE" -> "no route to that node";
            case "GOT_NAK" -> "rejected";
            case "TIMEOUT", "NO_RESPONSE" -> "timed out";
            case "NO_CHANNEL" -> "channel not found";
            case "TOO_LARGE" -> "message too large";
            case "DUTY_CYCLE_LIMIT" -> "radio is at its airtime limit, try later";
            case "RATE_LIMIT_EXCEEDED" -> "sending too fast, try later";
            case "PKI_UNKNOWN_PUBKEY" -> "we don't have that node's key yet";
            case "PKI_FAILED", "PKI_SEND_FAIL_PUBLIC_KEY" -> "encryption failed";
            default -> error.toLowerCase().replace('_', ' ');
        };
    }

    private void trim() {
        if (items.size() > capacity) {
            items.subList(0, items.size() - capacity).clear();
        }
    }

    private int indexOfOutgoing(long packetId) {
        for (int i = items.size() - 1; i >= 0; i--) {
            MessageView m = items.get(i);
            if (m.outgoing() && m.id() == packetId) {
                return i;
            }
        }
        return -1;
    }

    /** meshtasticd can hand us the same packet twice (e.g. heard directly and via a relay). */
    private boolean isDuplicate(MessageView view) {
        for (int i = items.size() - 1, seen = 0; i >= 0 && seen < 50; i--, seen++) {
            MessageView m = items.get(i);
            if (m.id() == view.id() && m.fromId().equals(view.fromId())) {
                return true;
            }
        }
        return false;
    }

    MessageView toView(TextMessage msg) {
        long me = mesh.myNodeNum();
        boolean outgoing = msg.from() == me;
        boolean direct = !msg.isBroadcast();
        String channelName = channelName(msg.channel());
        String toId = direct ? Node.idOf(msg.to()) : "^all";
        String toName = direct ? nodes.nameOf(msg.to()) : channelName;
        boolean secure = outgoing
                ? direct && nodes.get(msg.to()).map(Node::hasPublicKey).orElse(false)
                : msg.pkiEncrypted();
        return new MessageView(msg.id(), msg.received().toEpochMilli(),
                Node.idOf(msg.from()), outgoing ? "you" : nodes.nameOf(msg.from()),
                toId, toName, msg.channel(), channelName, msg.text(),
                outgoing, direct, secure, msg.viaMqtt(), msg.hopsAway(), msg.snr(), msg.rssi(),
                outgoing ? SENDING : null, null);
    }

    private String channelName(int index) {
        return mesh.channels().stream()
                .filter(c -> c.index() == index)
                .map(ChannelInfo::name)
                .findFirst()
                .orElse("Channel " + index);
    }

    /** What the page needs to update one message's status: its key (fromId:id), status and note. */
    record DeliveryEvent(String key, String status, String note) {
        static DeliveryEvent of(MessageView m) {
            return new DeliveryEvent(m.fromId() + ":" + m.id(), m.delivery(), m.deliveryNote());
        }
    }
}
