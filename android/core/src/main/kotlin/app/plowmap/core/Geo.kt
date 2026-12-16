package app.plowmap.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** A WGS 84 coordinate in degrees. */
data class LatLon(val lat: Double, val lon: Double)

/** The closest point on a segment to some other point. */
data class SegmentProjection(
    /** Position along the segment: 0.0 at its start, 1.0 at its end. */
    val fraction: Double,
    /** Distance in metres from the projected point to the segment. */
    val distanceM: Double,
    /** The closest point on the segment. */
    val point: LatLon,
)

/** Small-scale geodesy for town-sized areas. */
object Geo {
    const val EARTH_RADIUS_M = 6_371_008.8
    private const val RAD = PI / 180.0

    /** Great-circle (haversine) distance in metres. */
    fun distanceM(a: LatLon, b: LatLon): Double {
        val dLat = (b.lat - a.lat) * RAD
        val dLon = (b.lon - a.lon) * RAD
        val sinLat = sin(dLat / 2)
        val sinLon = sin(dLon / 2)
        val h = sinLat * sinLat + cos(a.lat * RAD) * cos(b.lat * RAD) * sinLon * sinLon
        return 2 * EARTH_RADIUS_M * asin(min(1.0, sqrt(h)))
    }

    /** Initial bearing from [from] to [to], in degrees clockwise from north, 0 until 360. */
    fun bearingDeg(from: LatLon, to: LatLon): Double {
        val phi1 = from.lat * RAD
        val phi2 = to.lat * RAD
        val dLon = (to.lon - from.lon) * RAD
        val y = sin(dLon) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLon)
        return normalizeBearing(atan2(y, x) / RAD)
    }

    /** Maps any angle in degrees into 0 until 360. */
    fun normalizeBearing(deg: Double): Double {
        val r = deg % 360.0
        return if (r < 0) r + 360.0 else r
    }

    /** Smallest absolute difference between two bearings, 0..180 degrees. */
    fun bearingDifferenceDeg(a: Double, b: Double): Double {
        val d = abs(normalizeBearing(a) - normalizeBearing(b))
        return if (d > 180.0) 360.0 - d else d
    }

    /** Point reached by travelling [distanceM] metres from [origin] on [bearingDeg]. */
    fun destination(origin: LatLon, bearingDeg: Double, distanceM: Double): LatLon {
        val delta = distanceM / EARTH_RADIUS_M
        val theta = bearingDeg * RAD
        val phi1 = origin.lat * RAD
        val lambda1 = origin.lon * RAD
        val phi2 = asin(sin(phi1) * cos(delta) + cos(phi1) * sin(delta) * cos(theta))
        val lambda2 = lambda1 + atan2(
            sin(theta) * sin(delta) * cos(phi1),
            cos(delta) - sin(phi1) * sin(phi2),
        )
        return LatLon(phi2 / RAD, normalizeLon(lambda2 / RAD))
    }

    /** Linear interpolation between two nearby coordinates. */
    fun interpolate(a: LatLon, b: LatLon, fraction: Double): LatLon = when {
        fraction <= 0.0 -> a
        fraction >= 1.0 -> b
        else -> LatLon(a.lat + (b.lat - a.lat) * fraction, a.lon + (b.lon - a.lon) * fraction)
    }

    /**
     * Projects [p] onto the segment [a]–[b] using a local equirectangular projection centred on
     * [p]. Accurate to well under a metre for segments up to a few kilometres long.
     */
    fun project(p: LatLon, a: LatLon, b: LatLon): SegmentProjection {
        val kx = cos(p.lat * RAD) * RAD * EARTH_RADIUS_M
        val ky = RAD * EARTH_RADIUS_M
        val ax = (a.lon - p.lon) * kx
        val ay = (a.lat - p.lat) * ky
        val dx = (b.lon - a.lon) * kx
        val dy = (b.lat - a.lat) * ky
        val lengthSquared = dx * dx + dy * dy
        val t = if (lengthSquared == 0.0) 0.0 else ((-ax * dx - ay * dy) / lengthSquared).coerceIn(0.0, 1.0)
        val cx = ax + t * dx
        val cy = ay + t * dy
        return SegmentProjection(t, hypot(cx, cy), interpolate(a, b, t))
    }

    private fun normalizeLon(lon: Double): Double {
        var l = (lon + 540.0) % 360.0 - 180.0
        if (l == -180.0 && lon > 0) l = 180.0
        return l
    }
}
