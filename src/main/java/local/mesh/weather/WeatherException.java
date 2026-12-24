package local.mesh.weather;

/** A lookup failed; the message is short enough to send back over the mesh. */
public class WeatherException extends Exception {

    public WeatherException(String meshMessage) {
        super(meshMessage);
    }

    public WeatherException(String meshMessage, Throwable cause) {
        super(meshMessage, cause);
    }
}
