package local.mesh.weather;

import java.util.List;

/**
 * Small-distance geometry for "how far is that warning": within a few dozen miles a flat projection
 * around the point of interest is accurate to well under 1%, far better than the positions we get.
 */
final class Geo {

    static final double KM_PER_MILE = 1.609344;
    private static final double KM_PER_DEG_LAT = 110.574;
    private static final double KM_PER_DEG_LON_AT_EQUATOR = 111.320;
    private static final String[] COMPASS = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};

    /** Distance in km and compass bearing (degrees from north) from a point to the nearest edge of a ring. */
    record Nearest(double km, double bearing) {
        boolean inside() {
            return km == 0;
        }
    }

    private Geo() {
    }

    /** The point {@code km} away from (lat, lon) towards {@code bearing} degrees, as [lat, lon]. */
    static double[] offset(double lat, double lon, double bearing, double km) {
        double rad = Math.toRadians(bearing);
        double dLat = km * Math.cos(rad) / KM_PER_DEG_LAT;
        double dLon = km * Math.sin(rad) / (KM_PER_DEG_LON_AT_EQUATOR * Math.cos(Math.toRadians(lat)));
        return new double[]{lat + dLat, lon + dLon};
    }

    /** Nearest point of a polygon ring of [lon, lat] pairs; distance 0 if (lat, lon) is inside it. */
    static Nearest nearest(double lat, double lon, List<double[]> ring) {
        double kmPerDegLon = KM_PER_DEG_LON_AT_EQUATOR * Math.cos(Math.toRadians(lat));
        int n = ring.size();
        double[] xs = new double[n];
        double[] ys = new double[n];
        for (int i = 0; i < n; i++) {
            xs[i] = (ring.get(i)[0] - lon) * kmPerDegLon; // east, km
            ys[i] = (ring.get(i)[1] - lat) * KM_PER_DEG_LAT; // north, km
        }
        boolean inside = false;
        double best = Double.MAX_VALUE;
        double bestX = 0;
        double bestY = 0;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            // ray casting from the origin along +x
            if ((ys[i] > 0) != (ys[j] > 0) && 0 < xs[j] + (0 - ys[j]) * (xs[i] - xs[j]) / (ys[i] - ys[j])) {
                inside = !inside;
            }
            // closest point of segment j -> i to the origin
            double dx = xs[i] - xs[j];
            double dy = ys[i] - ys[j];
            double len2 = dx * dx + dy * dy;
            double t = len2 == 0 ? 0 : Math.max(0, Math.min(1, -(xs[j] * dx + ys[j] * dy) / len2));
            double px = xs[j] + t * dx;
            double py = ys[j] + t * dy;
            double d = Math.hypot(px, py);
            if (d < best) {
                best = d;
                bestX = px;
                bestY = py;
            }
        }
        if (inside) {
            return new Nearest(0, 0);
        }
        double bearing = (Math.toDegrees(Math.atan2(bestX, bestY)) + 360) % 360;
        return new Nearest(best, bearing);
    }

    /** 8-point compass name for a bearing, e.g. 300 degrees -> "NW". */
    static String compass(double bearing) {
        return COMPASS[(int) Math.round(((bearing % 360) + 360) % 360 / 45) % 8];
    }

    /** Rounds to 2 decimals (about 1 km) so nearby lookups share cache entries. */
    static double round2(double degrees) {
        return Math.round(degrees * 100) / 100.0;
    }
}
