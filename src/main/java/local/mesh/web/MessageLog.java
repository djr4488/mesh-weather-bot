package local.mesh.web;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;
import local.mesh.radio.ChannelInfo;
import local.mesh.radio.MeshConnection;
import local.mesh.radio.Node;
import local.mesh.radio.NodeDb;
import local.mesh.radio.TextMessage;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;

/** The most recent text messages (received and sent), kept in memory for the web page. */
@ApplicationScoped
public class MessageLog {

    @Inject
    NodeDb nodes;

    @Inject
    MeshConnection mesh;

    @Inject
    LiveEvents live;

    @ConfigProperty(name = "web.history-size", defaultValue = "500")
    int capacity;

    private final Deque<MessageView> items = new ArrayDeque<>();

    void onText(@ObservesAsync TextMessage msg) {
        add(toView(msg));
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
            items.addLast(view);
            while (items.size() > capacity) {
                items.removeFirst();
            }
        }
        live.send("msg", view);
    }

    /** meshtasticd can hand us the same packet twice (e.g. heard directly and via a relay). */
    private boolean isDuplicate(MessageView view) {
        Iterator<MessageView> it = items.descendingIterator();
        for (int i = 0; i < 50 && it.hasNext(); i++) {
            MessageView m = it.next();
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
                outgoing, direct, secure, msg.viaMqtt(), msg.hopsAway());
    }

    private String channelName(int index) {
        return mesh.channels().stream()
                .filter(c -> c.index() == index)
                .map(ChannelInfo::name)
                .findFirst()
                .orElse("Channel " + index);
    }
}
