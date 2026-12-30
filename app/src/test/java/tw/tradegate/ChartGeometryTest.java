package tw.tradegate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class ChartGeometryTest {
    private static ChartGeometry geometry(int slots, double... values) {
        return new ChartGeometry(10, 20, 210, 120, slots, new ChartGeometry.Range().add(values));
    }

    @Test
    public void highestAndLowestFitInside() {
        ChartGeometry g = geometry(4, 100, 150, 80);
        assertTrue(g.y(150) > 20 && g.y(150) < 30);
        assertTrue(g.y(80) < 120 && g.y(80) > 110);
        assertEquals("中間價在正中間", 70, g.y(115), 0.01);
        assertTrue("價格高的在上面", g.y(140) < g.y(90));
    }

    @Test
    public void outsidePricesStickToTheEdge() {
        ChartGeometry g = geometry(4, 100, 150);
        assertEquals(20, g.y(9999), 0);
        assertEquals(120, g.y(-5), 0);
        assertEquals(20, g.y(Double.POSITIVE_INFINITY), 0);
    }

    @Test
    public void flatPriceIsDrawnInTheMiddle() {
        for (double flat : new double[] {100, 0, 1e-8, 5e6}) {
            ChartGeometry g = geometry(4, flat, flat);
            assertTrue(g.lo < g.hi);
            assertEquals(70, g.y(flat), 0.01);
            assertTrue(!g.ticks().isEmpty() && g.ticks().size() < 9);
        }
    }

    @Test
    public void missingValuesDoNotCount() {
        ChartGeometry g = geometry(4, Double.NaN, 100, Double.POSITIVE_INFINITY, 200);
        assertEquals(96, g.lo, 1e-9);
        assertEquals(204, g.hi, 1e-9);
        ChartGeometry none = geometry(4, Double.NaN);
        assertTrue(none.lo < none.hi);
    }

    @Test
    public void slotsShareTheWidth() {
        ChartGeometry g = geometry(4, 1, 2);
        assertEquals(35, g.x(0), 0.001);
        assertEquals(185, g.x(3), 0.001);
        assertEquals(210, g.slotStart(4), 0.001);
        assertEquals("太寬時封頂", 6, g.half(6), 0);
        ChartGeometry many = geometry(122, 1, 2);
        assertTrue("相鄰兩根不重疊", 2 * many.half(6) < many.x(1) - many.x(0));
    }

    @Test
    public void ticksAreRoundAndInRange() {
        assertEquals(List.of(80.0, 100.0, 120.0, 140.0), geometry(4, 80, 150).ticks());
        for (double top : new double[] {100.5, 101, 130, 199, 350, 777, 12345}) {
            ChartGeometry g = geometry(4, 100, top);
            List<Double> t = g.ticks();
            assertTrue(top + " " + t, t.size() >= 3 && t.size() <= 7);
            for (double v : t) assertTrue(v >= g.lo && v <= g.hi);
        }
    }

    @Test
    public void noRoomDoesNotCrash() {
        ChartGeometry g = new ChartGeometry(0, 10, -5, 2, 0, new ChartGeometry.Range().add(1, 2));
        assertEquals(0, g.x(0), 0);
        assertEquals(10, g.y(1.5), 0);
    }
}
