package app.plowmap.core

import kotlin.math.max
import kotlin.math.min

/**
 * Estimates the time left on a route. Plow stretches are slower than deadhead stretches; the
 * per-metre times are scaled so the whole route takes the solver's planned duration, which also
 * spreads refill and turn time over the route.
 */
class RouteTimeEstimator(
    private val route: NavRoute,
    plowSpeedKph: Double = DEFAULT_PLOW_SPEED_KPH,
    deadheadSpeedKph: Double = DEFAULT_DEADHEAD_SPEED_KPH,
) {
    private val plowMinPerM = 60.0 / (plowSpeedKph * 1000.0)
    private val deadheadMinPerM = 60.0 / (deadheadSpeedKph * 1000.0)
    private val scale: Double

    init {
        val baseTotal = remainingBaseMinutes(0.0)
        val planned = route.durationMin
        scale = if (planned != null && planned > 0 && baseTotal > 0) planned / baseTotal else 1.0
    }

    /** Minutes left when the truck is [distanceAlongM] metres along the route. */
    fun remainingMinutes(distanceAlongM: Double): Double = remainingBaseMinutes(distanceAlongM) * scale

    private fun remainingBaseMinutes(distanceAlongM: Double): Double {
        var total = 0.0
        for (i in route.instructions.indices) {
            val start = route.maneuverDistanceM(i)
            val end = route.stretchEndM(i)
            val left = max(0.0, end - max(start, min(distanceAlongM, end)))
            total += left * if (route.instructions[i].plow) plowMinPerM else deadheadMinPerM
        }
        return total
    }

    companion object {
        const val DEFAULT_PLOW_SPEED_KPH = 22.0
        const val DEFAULT_DEADHEAD_SPEED_KPH = 45.0
    }
}
