package local.mesh.web;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;
import jakarta.ws.rs.sse.Sse;
import jakarta.ws.rs.sse.SseBroadcaster;
import jakarta.ws.rs.sse.SseEventSink;
import local.mesh.radio.MeshStatus;
import local.mesh.radio.NodeUpdated;
import org.jboss.logging.Logger;
import tools.jackson.databind.ObjectMapper;

/**
 * Pushes live updates to every open page as server-sent events:
 * {@code msg} (a {@link MessageView}), {@code node} (a Node) and {@code status} (a MeshStatus).
 */
@ApplicationScoped
public class LiveEvents {

    private static final Logger LOG = Logger.getLogger(LiveEvents.class);

    @Inject
    ObjectMapper mapper;

    private volatile Sse sse;
    private volatile SseBroadcaster broadcaster;

    synchronized void register(Sse sse, SseEventSink sink) {
        if (broadcaster == null) {
            this.sse = sse;
            this.broadcaster = sse.newBroadcaster();
        }
        broadcaster.register(sink);
    }

    void send(String name, Object data) {
        SseBroadcaster b = broadcaster;
        if (b == null) {
            return; // nobody has opened the page yet
        }
        try {
            String json = mapper.writeValueAsString(data);
            b.broadcast(sse.newEventBuilder().name(name).data(json).build());
        } catch (RuntimeException e) {
            LOG.debugf("Could not push %s event: %s", name, e.getMessage());
        }
    }

    void onNode(@ObservesAsync NodeUpdated event) {
        send("node", event.node());
    }

    void onStatus(@ObservesAsync MeshStatus status) {
        send("status", status);
    }
}
