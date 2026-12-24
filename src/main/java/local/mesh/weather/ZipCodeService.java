package local.mesh.weather;

import tools.jackson.databind.JsonNode;
import io.quarkus.cache.CacheResult;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.io.IOException;

/** Resolves a US zip code to a town and coordinates using the free zippopotam.us API. */
@ApplicationScoped
public class ZipCodeService {

    @Inject
    JsonHttp http;

    /** Successful lookups are cached; failures are not, since exceptions are never cached. */
    @CacheResult(cacheName = "zip")
    public Place lookup(String zip) throws WeatherException {
        JsonNode json;
        try {
            json = http.get("https://api.zippopotam.us/us/" + zip)
                    .orElseThrow(() -> new WeatherException("Zip " + zip + " not found (US zips only)"));
        } catch (IOException e) {
            throw new WeatherException("Zip lookup unavailable, try later", e);
        }
        JsonNode place = json.path("places").path(0);
        if (place.isMissingNode()) {
            throw new WeatherException("Zip " + zip + " not found (US zips only)");
        }
        return new Place(
                zip,
                place.path("place name").asString(),
                place.path("state abbreviation").asString(),
                Double.parseDouble(place.path("latitude").asString()),
                Double.parseDouble(place.path("longitude").asString()));
    }
}
