package local.mesh.web;

import io.quarkus.qute.CheckedTemplate;
import io.quarkus.qute.TemplateInstance;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.sse.Sse;
import jakarta.ws.rs.sse.SseEventSink;
import local.mesh.radio.ChannelInfo;
import local.mesh.radio.MeshConnection;
import local.mesh.radio.MeshStatus;
import local.mesh.radio.Node;
import local.mesh.radio.NodeDb;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

/** The web page: map, node list and messages, plus its live-update stream and send endpoint. */
@Path("/")
public class WebResource {

    private static final Logger LOG = Logger.getLogger(WebResource.class);
    private static final long RECENT_SECONDS = 15 * 60;

    @CheckedTemplate
    static class Templates {
        static native TemplateInstance index(String meId, String meName, String chUtil, MeshStatus status,
                                             List<Node> nodes, int recentCount, List<ChannelInfo> channels,
                                             List<MessageView> messages, String nodesJson, int maxBytes);
    }

    /** Body of POST /send. {@code to} is "ch:0" for a channel or "node:!1234abcd" for a DM. */
    public record SendRequest(String to, String text) {
    }

    /** Body of POST /traceroute: the node id to trace, e.g. "!1234abcd". */
    public record TraceRequest(String to) {
    }

    @Inject
    MeshConnection mesh;

    @Inject
    NodeDb nodes;

    @Inject
    MessageLog messages;

    @Inject
    StatusLog statusLog;

    @Inject
    LiveEvents live;

    @Inject
    ObjectMapper mapper;

    @ConfigProperty(name = "web.max-message-bytes", defaultValue = "200")
    int maxBytes;

    @GET
    @Produces(MediaType.TEXT_HTML)
    public TemplateInstance index() {
        MeshStatus status = mesh.status();
        List<Node> all = nodes.all();
        long me = mesh.myNodeNum();
        Optional<Node> self = me < 0 ? Optional.empty() : nodes.get(me);
        long cutoff = System.currentTimeMillis() / 1000 - RECENT_SECONDS;
        int recent = (int) all.stream().filter(n -> n.num() != me && n.lastHeard() >= cutoff).count();
        return Templates.index(
                status.myNodeId(),
                self.map(Node::name).orElse(status.connected() ? "My node" : "Not connected"),
                self.map(NodeFormats::chUtilText).orElse("?"),
                status,
                all,
                recent,
                mesh.channels(),
                messages.recent(),
                scriptSafeJson(all),
                maxBytes);
    }

    @GET
    @Path("events")
    @Produces(MediaType.SERVER_SENT_EVENTS)
    public void events(@Context SseEventSink sink, @Context Sse sse) {
        live.register(sse, sink);
    }

    @GET
    @Path("api/nodes")
    @Produces(MediaType.APPLICATION_JSON)
    public List<Node> nodeList() {
        return nodes.all();
    }

    @GET
    @Path("api/status-log")
    @Produces(MediaType.APPLICATION_JSON)
    public List<StatusLog.Entry> statusLog() {
        return statusLog.recent();
    }

    @POST
    @Path("traceroute")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.TEXT_PLAIN)
    public Response traceroute(TraceRequest request) {
        long dest;
        try {
            dest = Node.numOf(request == null || request.to() == null ? "" : request.to());
        } catch (NumberFormatException e) {
            return bad("Not a node id");
        }
        if (dest == mesh.myNodeNum()) {
            return bad("That is this node");
        }
        if (!mesh.isReady()) {
            return Response.status(Response.Status.SERVICE_UNAVAILABLE)
                    .entity("Not connected to the node right now; try again in a moment").build();
        }
        try {
            mesh.sendTraceroute(dest);
        } catch (IllegalStateException e) {
            return Response.status(429).entity(e.getMessage()).build();
        } catch (IOException e) {
            return Response.status(Response.Status.SERVICE_UNAVAILABLE)
                    .entity("Could not send: " + e.getMessage()).build();
        }
        LOG.infof("Web traceroute to %s", Node.idOf(dest));
        return Response.accepted("Traceroute sent").build();
    }

    @POST
    @Path("send")
    @Consumes(MediaType.APPLICATION_JSON) // also stops plain cross-site form posts
    @Produces(MediaType.TEXT_PLAIN)
    public Response send(SendRequest request) {
        String text = request == null || request.text() == null ? "" : request.text().strip();
        if (text.isEmpty()) {
            return bad("Message is empty");
        }
        int bytes = text.getBytes(StandardCharsets.UTF_8).length;
        if (bytes > maxBytes) {
            return bad("Message is " + bytes + " bytes; the limit is " + maxBytes);
        }
        String to = request.to() == null ? "" : request.to();
        long dest;
        int channel;
        try {
            if (to.startsWith("ch:")) {
                channel = Integer.parseInt(to.substring(3));
                if (mesh.channels().stream().noneMatch(c -> c.index() == channel)) {
                    return bad("No channel " + channel + " on this node");
                }
                dest = MeshConnection.BROADCAST;
            } else if (to.startsWith("node:")) {
                dest = Node.numOf(to.substring(5));
                if (dest == mesh.myNodeNum()) {
                    return bad("That is this node");
                }
                // The node encrypts DMs with the recipient's public key when it has one;
                // otherwise they fall back to the primary channel's key.
                channel = 0;
            } else {
                return bad("Pick a channel or a node to send to");
            }
        } catch (NumberFormatException e) {
            return bad("Not a valid recipient: " + to);
        }
        if (!mesh.isReady()) {
            return Response.status(Response.Status.SERVICE_UNAVAILABLE)
                    .entity("Not connected to the node right now; try again in a moment").build();
        }
        try {
            mesh.sendText(dest, channel, text, 0);
        } catch (IOException e) {
            LOG.warnf("Web send failed: %s", e.getMessage());
            return Response.status(Response.Status.SERVICE_UNAVAILABLE)
                    .entity("Could not send: " + e.getMessage()).build();
        }
        LOG.infof("Web -> %s: \"%s\"", dest == MeshConnection.BROADCAST ? "channel " + channel : Node.idOf(dest), text);
        return Response.accepted("Sent").build();
    }

    private static Response bad(String message) {
        return Response.status(Response.Status.BAD_REQUEST).entity(message).build();
    }

    /** JSON for an inline script tag; escaping '<' keeps a node named "</script>" from breaking out. */
    private String scriptSafeJson(Object value) {
        return mapper.writeValueAsString(value).replace("<", "\\u003c");
    }
}
