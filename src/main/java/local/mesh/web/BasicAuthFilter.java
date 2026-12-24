package local.mesh.web;

import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.resteasy.reactive.server.ServerRequestFilter;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Optional;

/**
 * HTTP Basic login for every page and API call. Anyone who gets in can send messages as our node,
 * so the page stays switched off until {@code web.password} is set.
 */
public class BasicAuthFilter {

    @ConfigProperty(name = "web.username", defaultValue = "mesh")
    String username;

    @ConfigProperty(name = "web.password")
    Optional<String> password;

    @ServerRequestFilter(preMatching = true)
    public Optional<Response> check(ContainerRequestContext ctx) {
        String expectedPassword = password.map(String::strip).orElse("");
        if (expectedPassword.isEmpty()) {
            return Optional.of(Response.status(Response.Status.SERVICE_UNAVAILABLE)
                    .type(MediaType.TEXT_PLAIN_TYPE)
                    .entity("The web page is off until web.password is set "
                            + "(see README: /opt/mesh-weather-bot/config/application.properties).")
                    .build());
        }
        if (matches(ctx.getHeaderString(HttpHeaders.AUTHORIZATION), expectedPassword)) {
            return Optional.empty();
        }
        return Optional.of(Response.status(Response.Status.UNAUTHORIZED)
                .header(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"mesh\", charset=\"UTF-8\"")
                .type(MediaType.TEXT_PLAIN_TYPE)
                .entity("Login required")
                .build());
    }

    private boolean matches(String header, String expectedPassword) {
        if (header == null || !header.regionMatches(true, 0, "Basic ", 0, 6)) {
            return false;
        }
        byte[] given;
        try {
            given = Base64.getDecoder().decode(header.substring(6).strip());
        } catch (IllegalArgumentException e) {
            return false;
        }
        byte[] expected = (username + ":" + expectedPassword).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, given); // constant-time compare
    }
}
