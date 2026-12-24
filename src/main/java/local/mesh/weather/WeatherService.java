package local.mesh.weather;

import io.quarkus.cache.CacheResult;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;

import java.util.List;

/** zip -> one-line weather summary, cached per zip so repeat requests cost no API calls. */
@ApplicationScoped
public class WeatherService {

    @Inject
    ZipCodeService zips;

    @Inject
    NwsClient nws;

    @ConfigProperty(name = "bot.forecast-periods", defaultValue = "2")
    int forecastPeriods;

    @ConfigProperty(name = "bot.max-reply-bytes", defaultValue = "200")
    int maxReplyBytes;

    @CacheResult(cacheName = "weather-summary")
    public String summaryFor(String zip) throws WeatherException {
        Place place = zips.lookup(zip);
        NwsClient.ForecastUrls urls = nws.forecastUrls(place.latitude(), place.longitude());
        Period now = nws.periods(urls.hourly()).getFirst();
        List<Period> daily = nws.periods(urls.daily());
        return WeatherFormatter.format(place, now, daily, forecastPeriods, maxReplyBytes);
    }
}
