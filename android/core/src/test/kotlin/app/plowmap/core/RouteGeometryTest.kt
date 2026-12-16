package app.plowmap.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteGeometryTest {

    private fun lengthOf(points: List<LatLon>) = points.zipWithNext { a, b -> Geo.distanceM(a, b) }.sum()

    @Test
    fun `remaining route is split by blade state`() {
        val route = TestRoutes.lShape()
        val stretches = RouteGeometry.remaining(route, 0.0)
        assertEquals(listOf(false, true, false), stretches.map { it.plow })
        assertEquals(500.0, lengthOf(stretches[0].points), 0.5)
        assertEquals(500.0, lengthOf(stretches[1].points), 0.5)
        assertEquals(300.0, lengthOf(stretches[2].points), 0.5)
    }

    @Test
    fun `remaining route starts at the truck`() {
        val route = TestRoutes.lShape()
        val stretches = RouteGeometry.remaining(route, 750.0)
        assertEquals(listOf(true, false), stretches.map { it.plow })
        assertEquals(250.0, lengthOf(stretches[0].points), 0.5)
        assertTrue(RouteGeometry.remaining(route, route.lengthM).isEmpty())
    }

    @Test
    fun `stretches with the same blade state are merged`() {
        val route = TestRoutes.outAndBack()
        val stretches = RouteGeometry.remaining(route, 0.0)
        assertEquals(1, stretches.size)
        assertTrue(stretches[0].plow)
        assertEquals(2000.0, lengthOf(stretches[0].points), 1.0)
    }

    @Test
    fun `driven part ends at the truck`() {
        val route = TestRoutes.lShape()
        assertTrue(RouteGeometry.driven(route, 0.0).isEmpty())
        assertEquals(750.0, lengthOf(RouteGeometry.driven(route, 750.0)), 0.5)
    }

    @Test
    fun `bounds cover all points and pad outwards`() {
        val route = TestRoutes.lShape()
        val bounds = GeoBounds.of(route.path.points)
        assertTrue(bounds.isValid)
        assertEquals(TestRoutes.depot.lat, bounds.south, 1e-9)
        assertEquals(TestRoutes.depot.lon, bounds.west, 1e-9)

        val padded = bounds.padded(1000.0)
        assertEquals(1000.0, Geo.distanceM(LatLon(bounds.south, bounds.west), LatLon(padded.south, bounds.west)), 1.0)
        assertEquals(1000.0, Geo.distanceM(LatLon(bounds.south, bounds.east), LatLon(bounds.south, padded.east)), 5.0)
    }

    @Test
    fun `bounds from the API array`() {
        val bounds = GeoBounds.fromArray(listOf(-72.56, 42.63, -72.50, 42.67))!!
        assertEquals(-72.56, bounds.west, 0.0)
        assertEquals(42.67, bounds.north, 0.0)
        assertNull(GeoBounds.fromArray(listOf(1.0, 2.0, 3.0)))
        assertNull(GeoBounds.fromArray(listOf(-72.50, 42.63, -72.56, 42.67)))
        assertNull(GeoBounds.fromArray(null))
        assertFalse(GeoBounds(0.0, 95.0, 1.0, 96.0).isValid)
    }
}
