package app.plowmap.core

/**
 * A route polyline with precomputed cumulative distances and segment bearings.
 *
 * Segment `i` runs from `points[i]` to `points[i + 1]`.
 */
class RoutePath(points: List<LatLon>) {

    val points: List<LatLon> = points.toList()

    init {
        require(this.points.size >= 2) { "A route path needs at least two points" }
    }

    val segmentCount: Int = this.points.size - 1

    private val cumulative = DoubleArray(this.points.size)
    private val bearings = DoubleArray(segmentCount)

    init {
        for (i in 0 until segmentCount) {
            val a = this.points[i]
            val b = this.points[i + 1]
            cumulative[i + 1] = cumulative[i] + Geo.distanceM(a, b)
            bearings[i] = Geo.bearingDeg(a, b)
        }
    }

    /** Total length in metres. */
    val lengthM: Double = cumulative[segmentCount]

    /** Distance along the path from its start to point [index]. */
    fun distanceAtPoint(index: Int): Double = cumulative[index.coerceIn(0, segmentCount)]

    fun segmentLengthM(segment: Int): Double = cumulative[segment + 1] - cumulative[segment]

    fun segmentBearingDeg(segment: Int): Double = bearings[segment]

    /** Distance along the path of the point at [fraction] of [segment]. */
    fun distanceAlong(segment: Int, fraction: Double): Double =
        cumulative[segment] + segmentLengthM(segment) * fraction

    /** Index of the segment containing [distanceM] (clamped to the path). */
    fun segmentAt(distanceM: Double): Int {
        if (distanceM <= 0.0) return 0
        if (distanceM >= lengthM) return segmentCount - 1
        var lo = 0
        var hi = segmentCount - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (cumulative[mid] <= distanceM) lo = mid else hi = mid - 1
        }
        return lo
    }

    /** The coordinate [distanceM] metres along the path (clamped to the path). */
    fun pointAt(distanceM: Double): LatLon {
        val d = distanceM.coerceIn(0.0, lengthM)
        val segment = segmentAt(d)
        val length = segmentLengthM(segment)
        val fraction = if (length == 0.0) 0.0 else ((d - cumulative[segment]) / length).coerceIn(0.0, 1.0)
        return Geo.interpolate(points[segment], points[segment + 1], fraction)
    }

    /**
     * The part of the path between two distances, with interpolated end points and consecutive
     * duplicates removed. Returns a single point when the range is empty.
     */
    fun slice(fromM: Double, toM: Double): List<LatLon> {
        val from = fromM.coerceIn(0.0, lengthM)
        val to = toM.coerceIn(from, lengthM)
        val result = ArrayList<LatLon>()
        fun add(p: LatLon) {
            if (result.isEmpty() || result.last() != p) result.add(p)
        }
        add(pointAt(from))
        if (to > from) {
            val startSegment = segmentAt(from)
            val endSegment = segmentAt(to)
            for (i in startSegment + 1..endSegment) {
                if (cumulative[i] > from && cumulative[i] < to) add(points[i])
            }
            add(pointAt(to))
        }
        return result
    }
}
