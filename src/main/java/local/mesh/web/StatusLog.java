package local.mesh.web;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;
import local.mesh.radio.MeshConnection;
import local.mesh.radio.Node;
import local.mesh.radio.NodeDb;
import local.mesh.radio.StatusNote;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The page's Status tab: recent telemetry, positions, node info, traceroutes and connection events.
 * Memory only; it is for watching what is happening now, not a history.
 */
@ApplicationScoped
public class StatusLog {

    /** One line as the page shows it. */
    public record Entry(long time, String kind, String nodeId, String nodeName, String what, String text,
                        String signal) {
    }

    @Inject
    NodeDb nodes;

    @Inject
    MeshConnection mesh;

    @Inject
    LiveEvents live;

    @ConfigProperty(name = "web.status-size", defaultValue = "500")
    int capacity;

    /**
     * meshtasticd hands its own telemetry to API clients about once a minute, whether or not it goes out
     * over the air; one line per kind this often is plenty.
     */
    @ConfigProperty(name = "web.status-own-every", defaultValue = "10m")
    Duration ownEvery;

    private final Deque<Entry> entries = new ArrayDeque<>();
    private final Map<String, Long> lastOwn = new HashMap<>();

    void onNote(@ObservesAsync StatusNote note) {
        add(note);
    }

    void add(StatusNote note) {
        Entry entry;
        synchronized (this) {
            if (StatusNote.MINE.equals(note.kind())) {
                Long last = lastOwn.get(note.what());
                if (last != null && note.time() - last < ownEvery.toMillis()) {
                    return;
                }
                lastOwn.put(note.what(), note.time());
            }
            entry = toEntry(note);
            entries.addLast(entry);
            while (entries.size() > capacity) {
                entries.removeFirst();
            }
        }
        live.send("diag", entry);
    }

    /** Oldest first. */
    public synchronized List<Entry> recent() {
        return List.copyOf(entries);
    }

    private Entry toEntry(StatusNote note) {
        if (note.node() == 0) {
            return new Entry(note.time(), note.kind(), "", "", note.what(), note.text(), note.signal());
        }
        String name = note.node() == mesh.myNodeNum() ? "you" : nodes.nameOf(note.node());
        return new Entry(note.time(), note.kind(), Node.idOf(note.node()), name, note.what(), note.text(),
                note.signal());
    }
}
