package app.plowmap.core

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/** A west/south/east/north box in degrees. */
data class GeoBounds(val west: Double, val south: Double, val east: Double, val north: Double) {

    val isValid: Boolean
        get() = west.isFinite() && south.isFinite() && east.isFinite() && north.isFinite() &&
            west <= east && south <= north && south >= -90 && north <= 90

    /** The box grown by [metres] on every side. */
    fun padded(metres: Double): GeoBounds {
        val dLat = metres / METRES_PER_DEGREE
        val midLat = (south + north) / 2 * Math.PI / 180
        val dLon = metres / (METRES_PER_DEGREE * max(0.01, cos(midLat)))
        return GeoBounds(
            west = west - dLon,
            south = max(-90.0, south - dLat),
            east = east + dLon,
            north = min(90.0, north + dLat),
        )
    }

    companion object {
        private const val METRES_PER_DEGREE = 111_195.0

        fun of(points: List<LatLon>): GeoBounds {
            require(points.isNotEmpty()) { "No points" }
            var west = points[0].lon
            var east = west
            var south = points[0].lat
            var north = south
            for (p in points) {
                west = min(west, p.lon)
                east = max(east, p.lon)
                south = min(south, p.lat)
                north = max(north, p.lat)
            }
            return GeoBounds(west, south, east, north)
        }

        /** From the API's `[west, south, east, north]` array, or null if it is not a valid box. */
        fun fromArray(values: List<Double>?): GeoBounds? {
            if (values == null || values.size != 4) return null
            return GeoBounds(values[0], values[1], values[2], values[3]).takeIf { it.isValid }
        }
    }
}

/** Consecutive route path with one blade state, for drawing. */
data class RouteStretch(val plow: Boolean, val points: List<LatLon>)

/** Splits a route into drawable pieces around the truck's progress. */
object RouteGeometry {

    /**
     * The part of the route still to drive, from [distanceAlongM] to the end, as stretches with
     * one blade state each. Neighbouring stretches with the same state are merged.
     */
    fun remaining(route: NavRoute, distanceAlongM: Double): List<RouteStretch> {
        val result = ArrayList<RouteStretch>()
        var runStart = -1.0
        var runEnd = -1.0
        var runPlow = false
        for (i in route.instructions.indices) {
            val start = max(route.maneuverDistanceM(i), distanceAlongM)
            val end = route.stretchEndM(i)
            if (end <= start) continue
            val plow = route.instructions[i].plow
            if (runStart >= 0 && plow == runPlow && start <= runEnd + 1e-6) {
                runEnd = end
            } else {
                if (runStart >= 0) result.add(RouteStretch(runPlow, route.path.slice(runStart, runEnd)))
                runStart = start
                runEnd = end
                runPlow = plow
            }
        }
        if (runStart >= 0) result.add(RouteStretch(runPlow, route.path.slice(runStart, runEnd)))
        return result.filter { it.points.size >= 2 }
    }

    /** The part of the route already driven, from the start to [distanceAlongM]. */
    fun driven(route: NavRoute, distanceAlongM: Double): List<LatLon> =
        if (distanceAlongM <= 0.0) emptyList() else route.path.slice(0.0, distanceAlongM)
}
