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
 */
public record MessageView(long id, long time, String fromId, String fromName, String toId, String toName,
                          int channel, String channelName, String text, boolean outgoing, boolean direct,
                          boolean secure, boolean viaMqtt, Integer hops) {
}
