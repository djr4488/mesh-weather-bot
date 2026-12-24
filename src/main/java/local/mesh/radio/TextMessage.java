package local.mesh.radio;

import java.time.Instant;

/**
 * A text message received from the mesh, or one we sent (then {@code from} is our own node).
 *
 * @param from         sender node number (unsigned 32-bit, held in a long)
 * @param to           destination node number; {@link MeshConnection#BROADCAST} for channel messages
 * @param channel      channel index the message arrived on
 * @param text         message body
 * @param id           packet id, used to mark our answer as a reply
 * @param received     when the node received (or we sent) it
 * @param pkiEncrypted true if it arrived end-to-end encrypted with our public key
 * @param viaMqtt      true if it reached us through an MQTT gateway
 * @param hopsAway     hops it took to reach us, or null if unknown
 */
public record TextMessage(long from, long to, int channel, String text, long id, Instant received,
                          boolean pkiEncrypted, boolean viaMqtt, Integer hopsAway) {

    public boolean isBroadcast() {
        return to == MeshConnection.BROADCAST;
    }
}
