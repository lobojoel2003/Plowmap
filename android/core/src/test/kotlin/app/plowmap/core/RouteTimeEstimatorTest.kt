package app.plowmap.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteTimeEstimatorTest {

    // lShape: 500 m deadhead, 500 m plow, 300 m deadhead.
    private val deadheadMinPerM = 60.0 / 45_000.0
    private val plowMinPerM = 60.0 / 22_000.0
    private val baseTotal = 800 * deadheadMinPerM + 500 * plowMinPerM

    @Test
    fun `without a planned duration default speeds are used`() {
        val estimator = RouteTimeEstimator(TestRoutes.lShape())
        assertEquals(baseTotal, estimator.remainingMinutes(0.0), 0.01)
        assertEquals(0.0, estimator.remainingMinutes(1300.0), 1e-6)
        assertEquals(0.0, estimator.remainingMinutes(5000.0), 1e-6)
    }

    @Test
    fun `planned duration scales the estimate`() {
        val estimator = RouteTimeEstimator(TestRoutes.lShape(durationMin = 10.0))
        assertEquals(10.0, estimator.remainingMinutes(0.0), 0.001)
        val atPlowStart = (500 * plowMinPerM + 300 * deadheadMinPerM) / baseTotal * 10.0
        assertEquals(atPlowStart, estimator.remainingMinutes(500.0), 0.01)
        val midPlow = (250 * plowMinPerM + 300 * deadheadMinPerM) / baseTotal * 10.0
        assertEquals(midPlow, estimator.remainingMinutes(750.0), 0.01)
    }

    @Test
    fun `plow stretches take longer than deadhead stretches of the same length`() {
        val estimator = RouteTimeEstimator(TestRoutes.lShape(durationMin = 10.0))
        val deadheadPart = estimator.remainingMinutes(0.0) - estimator.remainingMinutes(500.0)
        val plowPart = estimator.remainingMinutes(500.0) - estimator.remainingMinutes(1000.0)
        assertTrue(plowPart > deadheadPart)
    }
}
