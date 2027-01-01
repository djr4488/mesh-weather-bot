package local.mesh.weather;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeoTest {

    // A square about 11 km on a side, north-east of the point (30.27, -97.74), as [lon, lat].
    private static final List<double[]> SQUARE = List.of(
            new double[]{-97.70, 30.30}, new double[]{-97.60, 30.30},
            new double[]{-97.60, 30.40}, new double[]{-97.70, 30.40}, new double[]{-97.70, 30.30});

    @Test
    void insideIsZero() {
        assertTrue(Geo.nearest(30.35, -97.65, SQUARE).inside());
    }

    @Test
    void distanceAndDirectionToNearestEdge() {
        // due west of the square's left edge by 0.05 degrees of longitude: about 4.8 km
        Geo.Nearest n = Geo.nearest(30.35, -97.75, SQUARE);
        assertEquals(4.8, n.km(), 0.1);
        assertEquals("E", Geo.compass(n.bearing()));

        // south-west of the bottom-left corner: the corner is nearest
        Geo.Nearest corner = Geo.nearest(30.27, -97.74, SQUARE);
        assertEquals("NE", Geo.compass(corner.bearing()));
        assertEquals(5.1, corner.km(), 0.2);
    }

    @Test
    void offsetGoesTheRightWay() {
        double[] north = Geo.offset(30.27, -97.74, 0, 40.2);
        assertEquals(30.27 + 40.2 / 110.574, north[0], 1e-6);
        double[] west = Geo.offset(30.27, -97.74, 270, 40.2);
        assertTrue(west[1] < -97.74);
        assertEquals(30.27, west[0], 1e-6);
    }

    @Test
    void compassPoints() {
        assertEquals("N", Geo.compass(10));
        assertEquals("NW", Geo.compass(300));
        assertEquals("N", Geo.compass(355));
        assertEquals("S", Geo.compass(180));
    }
}
