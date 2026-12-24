package local.mesh.radio;

/**
 * State of our connection to meshtasticd. Fired (async) whenever it changes.
 *
 * @param connected TCP connection is up
 * @param ready     the node has sent its full config and node list
 * @param myNodeId  our node's id, or empty until known
 */
public record MeshStatus(boolean connected, boolean ready, String myNodeId) {
}
