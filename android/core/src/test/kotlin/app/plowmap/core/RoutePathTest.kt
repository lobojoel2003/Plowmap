package app.plowmap.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RoutePathTest {

    private val a = TestRoutes.depot
    private val b = Geo.destination(a, 0.0, 100.0)
    private val c = Geo.destination(b, 90.0, 100.0)
    private val path = RoutePath(listOf(a, b, c))

    @Test
    fun `cumulative distances and bearings`() {
        assertEquals(2, path.segmentCount)
        assertEquals(200.0, path.lengthM, 0.01)
        assertEquals(100.0, path.distanceAtPoint(1), 0.01)
        assertEquals(0.0, path.segmentBearingDeg(0), 0.01)
        assertEquals(90.0, path.segmentBearingDeg(1), 0.1)
        assertEquals(150.0, path.distanceAlong(1, 0.5), 0.01)
    }

    @Test
    fun `segment lookup by distance is clamped`() {
        assertEquals(0, path.segmentAt(-5.0))
        assertEquals(0, path.segmentAt(50.0))
        assertEquals(1, path.segmentAt(path.distanceAtPoint(1)))
        assertEquals(1, path.segmentAt(150.0))
        assertEquals(1, path.segmentAt(500.0))
    }

    @Test
    fun `point at distance interpolates`() {
        assertEquals(0.0, Geo.distanceM(path.pointAt(150.0), Geo.destination(b, 90.0, 50.0)), 0.05)
        assertEquals(a, path.pointAt(-10.0))
        assertEquals(0.0, Geo.distanceM(path.pointAt(1_000.0), c), 0.01)
    }

    @Test
    fun `slice keeps inner vertices and interpolated ends`() {
        val slice = path.slice(50.0, 150.0)
        assertEquals(3, slice.size)
        assertEquals(50.0, Geo.distanceM(a, slice[0]), 0.05)
        assertEquals(b, slice[1])
        assertEquals(50.0, Geo.distanceM(b, slice[2]), 0.05)

        assertEquals(1, path.slice(120.0, 120.0).size)
        assertEquals(listOf(a, b, c), path.slice(0.0, path.lengthM))
    }

    @Test
    fun `a path needs two points`() {
        assertThrows(IllegalArgumentException::class.java) { RoutePath(listOf(a)) }
    }

    @Test
    fun `nav route sorts, clamps and renumbers instructions`() {
        val route = NavRoute(
            path = listOf(a, b, c),
            instructions = listOf(
                TestRoutes.instruction(ManeuverType.ARRIVE, 99, "Arrive", plow = false),
                TestRoutes.instruction(ManeuverType.DEPART, 0, "Depart", plow = false),
                TestRoutes.instruction(ManeuverType.TURN, 1, "Turn right", plow = true),
            ),
        )
        assertEquals(listOf("Depart", "Turn right", "Arrive"), route.instructions.map { it.text })
        assertEquals(listOf(0, 1, 2), route.instructions.map { it.index })
        assertEquals(2, route.instructions.last().pathIndex)
        assertEquals(100.0, route.maneuverDistanceM(1), 0.01)
        assertEquals(200.0, route.stretchEndM(1), 0.01)
        assertEquals(0, route.instructionIndexForSegment(0))
        assertEquals(1, route.instructionIndexForSegment(1))
    }

    @Test
    fun `nav route without instructions gets a depart instruction`() {
        val route = NavRoute(path = listOf(a, b), instructions = emptyList())
        assertEquals(1, route.instructions.size)
        assertEquals(ManeuverType.DEPART, route.instructions[0].type)
    }
}
