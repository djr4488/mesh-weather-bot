package local.mesh.weather;

/** A zip code resolved to a town and coordinates. */
public record Place(String zip, String name, String state, double latitude, double longitude) {
}
