package local.mesh.radio;

/**
 * The radio's answer about a packet we sent with want_ack: a Routing message whose request_id is our packet id.
 *
 * @param packetId the id of the packet we sent
 * @param from     who answered: the recipient (a real ack), or our own node when it heard another node
 *                 rebroadcast the packet (an "implicit ack")
 * @param error    Routing.Error name: NONE on success, otherwise why delivery failed, e.g. MAX_RETRANSMIT
 */
public record DeliveryUpdate(long packetId, long from, String error) {

    public boolean ok() {
        return "NONE".equals(error);
    }
}
