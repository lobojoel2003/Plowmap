package app.plowmap.core

import app.plowmap.core.TestRoutes.fixAlong
import app.plowmap.core.TestRoutes.fixAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteProgressTrackerTest {

    private val tolerance = 2.0

    @Test
    fun `progress before any fix is the start of the route`() {
        val tracker = RouteProgressTracker(TestRoutes.lShape())
        val p = tracker.progress
        assertEquals(MatchState.WAITING, p.matchState)
        assertEquals(0, p.currentInstructionIndex)
        assertEquals(1, p.nextInstructionIndex)
        assertEquals(500.0, p.distanceToNextManeuverM, tolerance)
        assertEquals(0.0, p.fractionComplete, 0.0)
        assertNull(p.distanceFromRouteM)
        assertFalse(p.offRoute)
    }

    @Test
    fun `straight path progress`() {
        val route = TestRoutes.longStraight()
        val tracker = RouteProgressTracker(route)
        var t = 0L
        for (d in listOf(0.0, 100.0, 250.0, 500.0, 1000.0, 2500.0)) {
            val p = tracker.update(fixAlong(route, d, t))
            assertEquals(MatchState.MATCHED, p.matchState)
            assertEquals(d, p.distanceAlongM, tolerance)
            assertEquals(d / 5000.0, p.fractionComplete, 0.001)
            assertEquals(5000.0 - d, p.remainingDistanceM, tolerance)
            assertEquals(5000.0 - d, p.distanceToNextManeuverM, tolerance)
            assertEquals(0, p.currentInstructionIndex)
            t += 20_000
        }
    }

    @Test
    fun `out and back on the same street uses the GPS heading`() {
        val route = TestRoutes.outAndBack()
        val tracker = RouteProgressTracker(route)
        var t = 0L
        for (d in listOf(0.0, 200.0, 400.0, 600.0, 800.0, 990.0)) {
            val p = tracker.update(fixAlong(route, d, t))
            assertEquals(d, p.distanceAlongM, tolerance)
            assertEquals(0, p.currentInstructionIndex)
            t += 20_000
        }

        // Turned around: 950 m from the depot again, now heading south.
        val south = route.path.pointAt(950.0)
        var p = tracker.update(fixAt(south, t, headingDeg = 180.0, speedMps = 8.0))
        assertEquals(1050.0, p.distanceAlongM, tolerance)
        assertEquals(1, p.currentInstructionIndex)
        assertEquals(2, p.nextInstructionIndex)
        assertEquals(950.0, p.distanceToNextManeuverM, tolerance)

        // 300 m from the depot on the way back is 1700 m along the route.
        t += 20_000
        val back = route.path.pointAt(300.0)
        p = tracker.update(fixAt(back, t, headingDeg = 180.0, speedMps = 8.0))
        assertEquals(1700.0, p.distanceAlongM, tolerance)
        assertEquals(1, p.currentInstructionIndex)
        assertEquals(0.85, p.fractionComplete, 0.001)
    }

    @Test
    fun `heading rejects the opposite direction even when it is closer in progress`() {
        val route = TestRoutes.outAndBack()
        val tracker = RouteProgressTracker(route)
        tracker.update(fixAlong(route, 0.0, 0L))
        tracker.update(fixAlong(route, 700.0, 60_000L, speedMps = null, withHeading = false))
        assertEquals(700.0, tracker.progress.distanceAlongM, tolerance)

        // Still 700 m out but driving south: only the return leg (1300 m along) fits.
        val p = tracker.update(fixAt(route.path.pointAt(700.0), 62_000L, headingDeg = 181.0, speedMps = 6.0))
        assertEquals(1300.0, p.distanceAlongM, tolerance)
    }

    @Test
    fun `a stopped truck stays on its current direction`() {
        val route = TestRoutes.outAndBack()
        val tracker = RouteProgressTracker(route)
        tracker.update(fixAlong(route, 0.0, 0L))
        tracker.update(fixAlong(route, 280.0, 30_000L))
        val p = tracker.update(fixAt(route.path.pointAt(300.0), 32_000L, headingDeg = 0.0, speedMps = 0.0))
        assertEquals(300.0, p.distanceAlongM, tolerance)
        assertEquals(0, p.currentInstructionIndex)
    }

    @Test
    fun `course is derived from consecutive fixes when the GPS reports none`() {
        val route = TestRoutes.outAndBack()
        val tracker = RouteProgressTracker(route)
        var t = 0L
        var d = 0.0
        while (d <= 990.0) {
            tracker.update(fixAlong(route, d, t, speedMps = null, withHeading = false))
            d += 30.0
            t += 3_000
        }
        assertEquals(990.0, tracker.progress.distanceAlongM, tolerance)

        // Coming back without any heading or speed in the fixes.
        tracker.update(fixAt(route.path.pointAt(960.0), t, headingDeg = null, speedMps = null))
        val p = tracker.update(fixAt(route.path.pointAt(930.0), t + 3_000, headingDeg = null, speedMps = null))
        assertEquals(1070.0, p.distanceAlongM, tolerance)
        assertEquals(1, p.currentInstructionIndex)
    }

    @Test
    fun `instructions advance at each maneuver`() {
        val route = TestRoutes.lShape()
        val tracker = RouteProgressTracker(route)

        var p = tracker.update(fixAlong(route, 250.0, 0L))
        assertEquals(0, p.currentInstructionIndex)
        assertEquals(250.0, p.distanceToNextManeuverM, tolerance)
        assertEquals(250.0, p.distanceSinceManeuverM, tolerance)

        p = tracker.update(fixAlong(route, 600.0, 20_000L))
        assertEquals(1, p.currentInstructionIndex)
        assertEquals(2, p.nextInstructionIndex)
        assertEquals(400.0, p.distanceToNextManeuverM, tolerance)
        assertEquals(100.0, p.distanceSinceManeuverM, tolerance)

        p = tracker.update(fixAlong(route, 1100.0, 40_000L))
        assertEquals(2, p.currentInstructionIndex)
        assertEquals(3, p.nextInstructionIndex)
        assertEquals(200.0, p.distanceToNextManeuverM, tolerance)
        assertFalse(p.arrived)

        p = tracker.update(fixAlong(route, 1290.0, 55_000L))
        assertEquals(3, p.currentInstructionIndex)
        assertNull(p.nextInstructionIndex)
        assertTrue(p.arrived)
    }

    @Test
    fun `starting at the depot of a loop matches the start, not the end`() {
        val route = TestRoutes.outAndBack()
        val tracker = RouteProgressTracker(route)
        val p = tracker.update(fixAt(TestRoutes.depot, 0L, speedMps = 0.0))
        assertEquals(0.0, p.distanceAlongM, tolerance)
        assertEquals(0, p.currentInstructionIndex)
        assertFalse(p.arrived)
    }

    @Test
    fun `off route after three far fixes and back on route after one close fix`() {
        val route = TestRoutes.lShape()
        val tracker = RouteProgressTracker(route)
        tracker.update(fixAlong(route, 250.0, 0L))

        val west = Geo.destination(route.path.pointAt(300.0), 270.0, 120.0)
        var p = tracker.update(fixAt(west, 2_000L, headingDeg = 0.0, speedMps = 8.0))
        assertFalse(p.offRoute)
        assertEquals(120.0, p.distanceFromRouteM!!, tolerance)
        p = tracker.update(fixAt(west, 4_000L, headingDeg = 0.0, speedMps = 8.0))
        assertFalse(p.offRoute)
        p = tracker.update(fixAt(west, 6_000L, headingDeg = 0.0, speedMps = 8.0))
        assertTrue(p.offRoute)
        assertEquals(MatchState.HELD, p.matchState)
        assertEquals(250.0, p.distanceAlongM, tolerance)

        p = tracker.update(fixAlong(route, 320.0, 8_000L))
        assertFalse(p.offRoute)
        assertEquals(MatchState.MATCHED, p.matchState)
        assertEquals(320.0, p.distanceAlongM, tolerance)
    }

    @Test
    fun `heading mismatch near the route does not count as off route`() {
        val route = TestRoutes.lShape()
        val tracker = RouteProgressTracker(route)
        tracker.update(fixAlong(route, 250.0, 0L))
        var p = tracker.progress
        for (i in 1..5) {
            p = tracker.update(fixAt(route.path.pointAt(260.0), i * 2_000L, headingDeg = 90.0, speedMps = 5.0))
        }
        assertFalse(p.offRoute)
        assertEquals(250.0, p.distanceAlongM, tolerance)
    }

    @Test
    fun `recovers after a GPS gap beyond the search window`() {
        val route = TestRoutes.longStraight()
        val tracker = RouteProgressTracker(route)
        tracker.update(fixAlong(route, 200.0, 0L))
        val p = tracker.update(fixAlong(route, 3500.0, 120_000L))
        assertEquals(MatchState.MATCHED, p.matchState)
        assertEquals(3500.0, p.distanceAlongM, tolerance)
    }

    @Test
    fun `widens the search after repeated misses`() {
        val route = TestRoutes.longStraight()
        val tracker = RouteProgressTracker(route)
        tracker.update(fixAlong(route, 200.0, 0L))

        var p = tracker.progress
        for (i in 1..3) {
            p = tracker.update(fixAlong(route, 3500.0 + i * 10, i * 2_000L))
            assertEquals(MatchState.HELD, p.matchState)
            assertEquals(200.0, p.distanceAlongM, tolerance)
        }
        p = tracker.update(fixAlong(route, 3540.0, 8_000L))
        assertEquals(MatchState.MATCHED, p.matchState)
        assertEquals(3540.0, p.distanceAlongM, tolerance)
    }

    @Test
    fun `small backward jitter is accepted, large backward jumps are not`() {
        val route = TestRoutes.longStraight()
        val tracker = RouteProgressTracker(route)
        tracker.update(fixAlong(route, 500.0, 0L))
        var p = tracker.update(fixAt(route.path.pointAt(485.0), 2_000L, speedMps = 0.0))
        assertEquals(485.0, p.distanceAlongM, tolerance)
        p = tracker.update(fixAt(route.path.pointAt(380.0), 4_000L, speedMps = 0.0))
        assertEquals(MatchState.HELD, p.matchState)
        assertEquals(485.0, p.distanceAlongM, tolerance)
    }

    @Test
    fun `inaccurate fixes are ignored`() {
        val route = TestRoutes.longStraight()
        val tracker = RouteProgressTracker(route)
        val before = tracker.update(fixAlong(route, 500.0, 0L))
        val after = tracker.update(fixAt(route.path.pointAt(900.0), 2_000L, accuracyM = 200.0))
        assertSame(before, after)
    }

    @Test
    fun `manual jump moves to the chosen instruction and tracking continues from there`() {
        val route = TestRoutes.lShape()
        val tracker = RouteProgressTracker(route)
        tracker.update(fixAlong(route, 100.0, 0L))

        var p = tracker.jumpToInstruction(2)
        assertEquals(MatchState.MANUAL, p.matchState)
        assertEquals(2, p.currentInstructionIndex)
        assertEquals(1000.0, p.distanceAlongM, tolerance)
        assertEquals(0.0, p.distanceSinceManeuverM, tolerance)

        p = tracker.update(fixAlong(route, 1100.0, 4_000L))
        assertEquals(MatchState.MATCHED, p.matchState)
        assertEquals(2, p.currentInstructionIndex)
        assertEquals(1100.0, p.distanceAlongM, tolerance)

        p = tracker.jumpToInstruction(99)
        assertEquals(3, p.currentInstructionIndex)
        assertTrue(p.arrived)

        p = tracker.jumpToInstruction(-4)
        assertEquals(0, p.currentInstructionIndex)
    }

    @Test
    fun `reset returns to the start`() {
        val route = TestRoutes.lShape()
        val tracker = RouteProgressTracker(route)
        tracker.update(fixAlong(route, 700.0, 0L))
        val p = tracker.reset()
        assertEquals(0.0, p.distanceAlongM, 0.0)
        assertEquals(MatchState.WAITING, p.matchState)
    }
}
