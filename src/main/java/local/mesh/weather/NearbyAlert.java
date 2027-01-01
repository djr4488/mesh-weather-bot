package local.mesh.weather;

/**
 * An alert and where it is relative to the person asking.
 *
 * @param alert     the alert
 * @param here      true if they are inside its outline, or in a county or zone it covers
 * @param miles     distance to the nearest edge of its outline; null when only its zones are known
 * @param direction compass direction towards it, e.g. "NW"; null when {@code here}
 */
public record NearbyAlert(Alert alert, boolean here, Double miles, String direction) {
}
