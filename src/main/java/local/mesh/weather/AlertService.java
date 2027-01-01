package local.mesh.weather;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Finds active NWS warnings (and optionally watches) within a radius of a point.
 * <p>
 * Warnings for storms (tornado, severe thunderstorm, flash flood) come with an outline, so we measure the
 * distance to it. Alerts issued for whole counties or zones (most watches, winter storms) have no outline,
 * so we check which counties lie around the point: the point itself plus 16 sample points on rings at half
 * and the full radius. Those samples also tell us which states to ask about, so a storm just across a
 * state line still counts.
 */
@ApplicationScoped
public class AlertService {

    private static final Logger LOG = Logger.getLogger(AlertService.class);

    @Inject
    NwsClient nws;

    @ConfigProperty(name = "alerts.radius-miles", defaultValue = "25")
    int radiusMiles;

    public int radiusMiles() {
        return radiusMiles;
    }

    public List<NearbyAlert> near(double lat, double lon, boolean includeWatches) throws WeatherException {
        PointArea center = nws.area(Geo.round2(lat), Geo.round2(lon));
        List<Sample> around = samplesAround(lat, lon);

        Set<String> states = new LinkedHashSet<>();
        states.add(center.state());
        around.forEach(sample -> states.add(sample.area().state()));

        Map<String, Alert> alerts = new LinkedHashMap<>();
        for (String state : states) {
            for (Alert a : nws.activeAlerts(state)) {
                alerts.putIfAbsent(a.id(), a);
            }
        }

        List<NearbyAlert> nearby = new ArrayList<>();
        for (Alert a : alerts.values()) {
            boolean wanted = a.kind() == Alert.Kind.WARNING || (includeWatches && a.kind() == Alert.Kind.WATCH);
            if (wanted) {
                locate(a, lat, lon, center, around).ifPresent(nearby::add);
            }
        }
        nearby.sort(ORDER);
        return nearby;
    }

    /** Warnings before watches, then the ones you're in, then nearest first. */
    static final Comparator<NearbyAlert> ORDER = Comparator
            .comparing((NearbyAlert n) -> n.alert().kind())
            .thenComparing(n -> !n.here())
            .thenComparing(n -> n.miles() == null ? Double.MAX_VALUE : n.miles());

    private Optional<NearbyAlert> locate(Alert a, double lat, double lon, PointArea center, List<Sample> around) {
        if (!a.polygons().isEmpty()) {
            Geo.Nearest best = null;
            for (List<double[]> ring : a.polygons()) {
                Geo.Nearest n = Geo.nearest(lat, lon, ring);
                if (best == null || n.km() < best.km()) {
                    best = n;
                }
            }
            double miles = best.km() / Geo.KM_PER_MILE;
            if (best.inside()) {
                return Optional.of(new NearbyAlert(a, true, 0.0, null));
            }
            return miles <= radiusMiles
                    ? Optional.of(new NearbyAlert(a, false, miles, Geo.compass(best.bearing())))
                    : Optional.empty();
        }
        if (center.covers(a)) {
            return Optional.of(new NearbyAlert(a, true, null, null));
        }
        for (Sample sample : around) {
            if (sample.area().covers(a)) {
                return Optional.of(new NearbyAlert(a, false, null, sample.direction()));
            }
        }
        return Optional.empty();
    }

    /** A county/zone lookup around the point, and which way it lies. */
    record Sample(String direction, PointArea area) {
    }

    /**
     * Counties around the point, nearer ring first so the first match in a direction is the closest one.
     * Points outside NWS coverage, like open water, are skipped.
     */
    private List<Sample> samplesAround(double lat, double lon) {
        List<Sample> samples = new ArrayList<>();
        double radiusKm = radiusMiles * Geo.KM_PER_MILE;
        for (double km : new double[]{radiusKm / 2, radiusKm}) {
            for (int bearing = 0; bearing < 360; bearing += 45) {
                double[] p = Geo.offset(lat, lon, bearing, km);
                try {
                    samples.add(new Sample(Geo.compass(bearing), nws.area(Geo.round2(p[0]), Geo.round2(p[1]))));
                } catch (WeatherException e) {
                    LOG.debugf("No NWS area %s at %.0f km: %s", Geo.compass(bearing), km, e.getMessage());
                }
            }
        }
        return samples;
    }
}
