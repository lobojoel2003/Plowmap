package app.plowmap.core

import kotlin.math.ceil
import kotlin.math.max

/** Synthetic routes around a fictional depot. */
internal object TestRoutes {
    val depot = LatLon(42.6500, -72.5300)

    /** A polyline from [start] along legs of (bearing, length), with a point every [stepM] metres. */
    fun polyline(start: LatLon, legs: List<Pair<Double, Double>>, stepM: Double = 50.0): List<LatLon> {
        val points = mutableListOf(start)
        for ((bearing, length) in legs) {
            val legStart = points.last()
            val steps = max(1, ceil(length / stepM).toInt())
            for (k in 1..steps) points.add(Geo.destination(legStart, bearing, length * k / steps))
        }
        return points
    }

    fun instruction(
        type: ManeuverType,
        pathIndex: Int,
        text: String,
        plow: Boolean,
        modifier: ManeuverModifier = ManeuverModifier.NONE,
    ) = NavInstruction(
        index = 0,
        type = type,
        modifier = modifier,
        text = text,
        streetName = null,
        distanceM = 0.0,
        plow = plow,
        pathIndex = pathIndex,
    )

    /**
     * 1 km north up a dead-end street, turn around, 1 km back: the same street in both directions.
     * Points 0..20 go north, 20..40 come back.
     */
    fun outAndBack(): NavRoute = NavRoute(
        path = polyline(depot, listOf(0.0 to 1000.0, 180.0 to 1000.0)),
        instructions = listOf(
            instruction(ManeuverType.DEPART, 0, "Plow north on Elm St", plow = true),
            instruction(ManeuverType.UTURN, 20, "Turn around at the cul-de-sac and plow Elm St", plow = true, modifier = ManeuverModifier.UTURN),
            instruction(ManeuverType.ARRIVE, 40, "Arrive at DPW Garage", plow = false),
        ),
    )

    /**
     * 500 m north on Mill St (blade up), right onto Elm St for 500 m (plow), right onto Oak St for
     * 300 m (blade up). Corners at points 10 and 20, end at point 26.
     */
    fun lShape(durationMin: Double? = null): NavRoute = NavRoute(
        path = polyline(depot, listOf(0.0 to 500.0, 90.0 to 500.0, 180.0 to 300.0)),
        instructions = listOf(
            instruction(ManeuverType.DEPART, 0, "Leave DPW Garage heading north on Mill St, blade up", plow = false),
            instruction(ManeuverType.TURN, 10, "Turn right onto Elm St and plow 0.3 mi", plow = true, modifier = ManeuverModifier.RIGHT),
            instruction(ManeuverType.TURN, 20, "Turn right onto Oak St, blade up", plow = false, modifier = ManeuverModifier.RIGHT),
            instruction(ManeuverType.ARRIVE, 26, "Arrive at the salt shed", plow = false),
        ),
        durationMin = durationMin,
    )

    /** A straight 5 km street heading north with a point every 100 m. */
    fun longStraight(): NavRoute = NavRoute(
        path = polyline(depot, listOf(0.0 to 5000.0), stepM = 100.0),
        instructions = listOf(
            instruction(ManeuverType.DEPART, 0, "Plow north on Main St", plow = true),
            instruction(ManeuverType.ARRIVE, 50, "Arrive at the town line", plow = false),
        ),
    )

    /** A fix on the route [distanceM] metres along it, driving in the route's direction. */
    fun fixAlong(
        route: NavRoute,
        distanceM: Double,
        timeMillis: Long,
        speedMps: Double? = 8.0,
        withHeading: Boolean = true,
    ): GpsFix {
        val p = route.path.pointAt(distanceM)
        val heading = route.path.segmentBearingDeg(route.path.segmentAt(distanceM))
        return GpsFix(
            lat = p.lat,
            lon = p.lon,
            timeMillis = timeMillis,
            headingDeg = if (withHeading) heading else null,
            speedMps = speedMps,
            accuracyM = 5.0,
        )
    }

    fun fixAt(
        p: LatLon,
        timeMillis: Long,
        headingDeg: Double? = null,
        speedMps: Double? = null,
        accuracyM: Double? = 5.0,
    ) = GpsFix(p.lat, p.lon, timeMillis, headingDeg, speedMps, accuracyM)
}
