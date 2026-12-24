package local.mesh.radio;

/**
 * A channel configured on our node.
 *
 * @param index   channel index (0 is the primary channel)
 * @param name    display name; the primary channel's empty name is shown as its preset, e.g. LongFast
 * @param primary true for the primary channel
 */
public record ChannelInfo(int index, String name, boolean primary) {
}
