package local.mesh.radio;

/**
 * One line for the page's Status tab: something the radio did or heard that isn't a text message.
 *
 * @param time   epoch millis
 * @param kind   {@link #CONNECTION}, {@link #MINE}, {@link #MESH} or {@link #TRACE}
 * @param node   the node it is about, or 0 for none
 * @param what   short label, e.g. "telemetry", "position", "traceroute"
 * @param text   the details
 * @param signal how it reached us, e.g. "direct · SNR -12.0 dB", or null
 */
public record StatusNote(long time, String kind, long node, String what, String text, String signal) {

    /** Our link to meshtasticd: connected, config loaded, dropped. */
    public static final String CONNECTION = "conn";
    /** Packets our own node produced (its telemetry, position, node info). */
    public static final String MINE = "mine";
    /** Telemetry, positions and node info heard from other nodes. */
    public static final String MESH = "mesh";
    /** Traceroutes: ours and their results, and other nodes tracing us. */
    public static final String TRACE = "trace";

    public static StatusNote now(String kind, long node, String what, String text) {
        return new StatusNote(System.currentTimeMillis(), kind, node, what, text, null);
    }
}
