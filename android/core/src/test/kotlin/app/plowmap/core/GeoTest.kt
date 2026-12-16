package app.plowmap.core

import org.junit.Assert.assertEquals
import org.junit.Test

class GeoTest {

    @Test
    fun `one degree of latitude is about 111 km`() {
        assertEquals(111_195.0, Geo.distanceM(LatLon(0.0, 0.0), LatLon(1.0, 0.0)), 1.0)
    }

    @Test
    fun `bearings point the right way`() {
        val o = LatLon(0.0, 0.0)
        assertEquals(0.0, Geo.bearingDeg(o, LatLon(1.0, 0.0)), 1e-9)
        assertEquals(90.0, Geo.bearingDeg(o, LatLon(0.0, 1.0)), 1e-9)
        assertEquals(180.0, Geo.bearingDeg(o, LatLon(-1.0, 0.0)), 1e-9)
        assertEquals(270.0, Geo.bearingDeg(o, LatLon(0.0, -1.0)), 1e-9)
    }

    @Test
    fun `bearing differences wrap around north`() {
        assertEquals(20.0, Geo.bearingDifferenceDeg(350.0, 10.0), 1e-9)
        assertEquals(180.0, Geo.bearingDifferenceDeg(90.0, 270.0), 1e-9)
        assertEquals(20.0, Geo.bearingDifferenceDeg(-10.0, 10.0), 1e-9)
        assertEquals(0.0, Geo.bearingDifferenceDeg(720.0, 0.0), 1e-9)
    }

    @Test
    fun `destination round-trips distance and bearing`() {
        val start = TestRoutes.depot
        val end = Geo.destination(start, 63.0, 1234.0)
        assertEquals(1234.0, Geo.distanceM(start, end), 0.01)
        assertEquals(63.0, Geo.bearingDeg(start, end), 0.01)
    }

    @Test
    fun `projection finds the closest point of a segment`() {
        val a = TestRoutes.depot
        val b = Geo.destination(a, 0.0, 1000.0)
        val p = Geo.destination(Geo.destination(a, 0.0, 500.0), 90.0, 30.0)
        val projection = Geo.project(p, a, b)
        assertEquals(0.5, projection.fraction, 0.001)
        assertEquals(30.0, projection.distanceM, 0.1)
        assertEquals(500.0, Geo.distanceM(a, projection.point), 0.5)
    }

    @Test
    fun `projection clamps to the segment ends`() {
        val a = TestRoutes.depot
        val b = Geo.destination(a, 0.0, 100.0)
        val beyond = Geo.destination(a, 0.0, 160.0)
        val projection = Geo.project(beyond, a, b)
        assertEquals(1.0, projection.fraction, 0.0)
        assertEquals(60.0, projection.distanceM, 0.1)

        val degenerate = Geo.project(beyond, a, a)
        assertEquals(0.0, degenerate.fraction, 0.0)
        assertEquals(160.0, degenerate.distanceM, 0.1)
    }
}
