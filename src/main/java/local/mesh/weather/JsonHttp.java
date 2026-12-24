package local.mesh.weather;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/** Minimal JSON-over-HTTP GET helper shared by the zip and NWS lookups. */
@ApplicationScoped
public class JsonHttp {

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    @Inject
    ObjectMapper mapper;

    /** NWS asks every client to identify itself; see application.properties. */
    @ConfigProperty(name = "weather.user-agent")
    String userAgent;

    /** GET a URL; empty on 404, exception on any other failure. */
    public Optional<JsonNode> get(String url) throws IOException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("User-Agent", userAgent)
                .header("Accept", "application/geo+json, application/json")
                .GET()
                .build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
        if (response.statusCode() == 404) {
            return Optional.empty();
        }
        if (response.statusCode() / 100 != 2) {
            throw new IOException("HTTP " + response.statusCode() + " from " + request.uri().getHost());
        }
        try {
            return Optional.of(mapper.readTree(response.body()));
        } catch (JacksonException e) {
            throw new IOException("bad JSON from " + request.uri().getHost(), e);
        }
    }
}
