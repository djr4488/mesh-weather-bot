package local.mesh.web;

/**
 * A text message as the web page shows it, with names resolved when it arrived.
 *
 * @param id          packet id
 * @param time        epoch milliseconds
 * @param fromId      sender id, e.g. !1234abcd
 * @param fromName    sender display name
 * @param toId        recipient id, or "^all" for channel messages
 * @param toName      recipient display name, or the channel name
 * @param channel     channel index
 * @param channelName channel display name
 * @param text        message body
 * @param outgoing    true if our node sent it (web page or bot reply)
 * @param direct      true for a DM, false for a channel message
 * @param secure      true if end-to-end encrypted (DMs to/from nodes with a public key)
 * @param viaMqtt     true if it reached us through an MQTT gateway
 * @param hops        hops it took to reach us, or null
 * @param snr         SNR in dB of the last leg (the sender if direct, else the relay that reached us), or null
 * @param rssi        RSSI in dBm of the last leg, or null
 * @param delivery    for messages we sent: sending, relayed, delivered, failed or unconfirmed; null otherwise
 * @param deliveryNote why it failed, e.g. "no relay heard"; null otherwise
 */
public record MessageView(long id, long time, String fromId, String fromName, String toId, String toName,
                          int channel, String channelName, String text, boolean outgoing, boolean direct,
                          boolean secure, boolean viaMqtt, Integer hops, Float snr, Integer rssi,
                          String delivery, String deliveryNote) {

    public static final String SENDING = "sending";
    /** Another node rebroadcast it: it left our node, but nobody confirmed reading it. */
    public static final String RELAYED = "relayed";
    /** The recipient's node acknowledged it (DMs only). */
    public static final String DELIVERED = "delivered";
    public static final String FAILED = "failed";
    /** The radio never answered, e.g. because the connection dropped while we waited. */
    public static final String UNCONFIRMED = "unconfirmed";

    public MessageView withDelivery(String status, String note) {
        return new MessageView(id, time, fromId, fromName, toId, toName, channel, channelName, text,
                outgoing, direct, secure, viaMqtt, hops, snr, rssi, status, note);
    }
}
