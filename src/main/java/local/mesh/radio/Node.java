package local.mesh.radio;

/**
 * A snapshot of what our node knows about another node (or itself).
 *
 * @param num                node number (unsigned 32-bit, held in a long)
 * @param id                 node id as shown in the apps, e.g. {@code !1234abcd}
 * @param name               long name, or "Meshtastic xxxx" if we never got its user info
 * @param shortName          short name (up to 4 characters), may be empty
 * @param hwModel            hardware model enum name, e.g. HELTEC_V3; empty if unknown
 * @param role               device role enum name, e.g. CLIENT_MUTE; empty if unknown
 * @param hasUser            true once we have its user info (name, hardware, key)
 * @param hasPublicKey       true if DMs to it can be end-to-end encrypted
 * @param latitude           degrees, or null if it has not shared a position
 * @param longitude          degrees, or null
 * @param altitude           metres, or null
 * @param snr                SNR of the last packet heard from it, or null
 * @param lastHeard          epoch seconds, 0 if never heard directly
 * @param hopsAway           hops the last packet took to reach us, or null if unknown
 * @param batteryLevel       percent; 101 means externally powered; null if unknown
 * @param channelUtilization percent of airtime the node sees in use, or null
 * @param airUtilTx          percent of airtime the node itself transmits, or null
 * @param viaMqtt            true if we last heard it through an MQTT gateway
 * @param favorite           marked favorite on our node
 */
public record Node(
        long num,
        String id,
        String name,
        String shortName,
        String hwModel,
        String role,
        boolean hasUser,
        boolean hasPublicKey,
        Double latitude,
        Double longitude,
        Integer altitude,
        Float snr,
        long lastHeard,
        Integer hopsAway,
        Integer batteryLevel,
        Float channelUtilization,
        Float airUtilTx,
        boolean viaMqtt,
        boolean favorite) {

    public static String idOf(long num) {
        return String.format("!%08x", num);
    }

    /** Parses "!1234abcd" or "1234abcd"; throws NumberFormatException otherwise. */
    public static long numOf(String id) {
        String hex = id.startsWith("!") ? id.substring(1) : id;
        if (hex.length() != 8) {
            throw new NumberFormatException("Not a node id: " + id);
        }
        return Long.parseLong(hex, 16);
    }

    public boolean hasPosition() {
        return latitude != null && longitude != null;
    }
}
