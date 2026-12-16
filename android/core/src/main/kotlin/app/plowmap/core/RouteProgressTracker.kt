package app.plowmap.core

import kotlin.math.max
import kotlin.math.min

/** One position report from the GPS. */
data class GpsFix(
    val lat: Double,
    val lon: Double,
    val timeMillis: Long,
    /** Course over ground in degrees, if the receiver reported one. */
    val headingDeg: Double? = null,
    val speedMps: Double? = null,
    val accuracyM: Double? = null,
) {
    val position: LatLon get() = LatLon(lat, lon)
}

/** Tuning of [RouteProgressTracker]. The defaults suit plow trucks on town streets. */
data class TrackerConfig(
    /** How far ahead of the last match the normal search looks. */
    val forwardWindowM: Double = 2_000.0,
    /** How far behind the last match a fix may land (GPS jitter, creeping back). */
    val backwardToleranceM: Double = 30.0,
    /** A path segment is a candidate only if the fix is this close to it. */
    val matchRadiusM: Double = 50.0,
    /** A fix farther than this from every part of the route counts towards off-route. */
    val offRouteDistanceM: Double = 50.0,
    /** Consecutive far fixes before the truck is reported off route. */
    val offRouteFixCount: Int = 3,
    /** Candidates whose direction differs more than this from the GPS course are rejected. */
    val headingToleranceDeg: Double = 60.0,
    /** The GPS course is trusted only above this speed. */
    val headingMinSpeedMps: Double = 2.0,
    /** Unmatched fixes in a row before searching the whole route. */
    val wideSearchAfterMisses: Int = 3,
    /** Time without a match after which the whole route is searched (GPS gap, long detour). */
    val gpsGapMillis: Long = 30_000,
    /** Fixes less accurate than this are ignored. */
    val maxAccuracyM: Double = 75.0,
    /** Score cost per metre of jumping forward from the last match. */
    val forwardJumpPenalty: Double = 0.005,
    /** Score cost per metre of jumping backward from the last match. */
    val backwardJumpPenalty: Double = 0.05,
    /** Within this distance of the end of the route the truck has arrived. */
    val arrivalRadiusM: Double = 30.0,
    /** Minimum movement between two fixes to derive a course from them. */
    val derivedHeadingMinMoveM: Double = 8.0,
    /** Two fixes further apart in time than this are not used to derive a course. */
    val derivedHeadingMaxAgeMillis: Long = 10_000,
)

/** How the current progress was obtained. */
enum class MatchState {
    /** No GPS fix has been matched yet. */
    WAITING,

    /** The latest fix matched the route. */
    MATCHED,

    /** The latest fix did not match; progress is held at the last match. */
    HELD,

    /** The driver picked the instruction by hand and no fix has matched since. */
    MANUAL,
}

/** Where the truck is along its route. */
data class RouteProgress(
    val distanceAlongM: Double,
    val segmentIndex: Int,
    /** The matched point on the route path. */
    val position: LatLon,
    val currentInstructionIndex: Int,
    /** The upcoming maneuver, or null on the last instruction. */
    val nextInstructionIndex: Int?,
    /** Distance to the next maneuver, or to the end of the route on the last instruction. */
    val distanceToNextManeuverM: Double,
    /** Distance driven since the current instruction's maneuver point. */
    val distanceSinceManeuverM: Double,
    val remainingDistanceM: Double,
    val fractionComplete: Double,
    /** Distance from the latest fix to the nearest point of the route, if there is a fix. */
    val distanceFromRouteM: Double?,
    val offRoute: Boolean,
    val matchState: MatchState,
    val arrived: Boolean,
)

/**
 * Matches GPS fixes to a fixed plow route.
 *
 * Plow routes drive many streets twice, once in each direction, so the nearest segment alone is
 * ambiguous. The tracker searches forward from the last match, rejects segments pointing against
 * the GPS course when the truck is moving, and prefers small forward progress over jumps. When
 * nothing matches for a while (a GPS gap, a detour) it searches the whole route.
 */
class RouteProgressTracker(
    val route: NavRoute,
    private val config: TrackerConfig = TrackerConfig(),
) {
    private val path = route.path

    private var distanceAlong = 0.0
    private var segment = 0
    private var matchedPoint: LatLon = path.points.first()
    private var hasAnchor = false
    private var lastMatchMillis: Long? = null
    private var lastFix: GpsFix? = null
    private var misses = 0
    private var farFixes = 0
    private var distanceFromRoute: Double? = null
    private var state = MatchState.WAITING

    /** The latest progress. */
    var progress: RouteProgress = snapshot()
        private set

    /** Feeds one GPS fix and returns the updated progress. */
    fun update(fix: GpsFix): RouteProgress {
        val previous = lastFix
        val accuracy = fix.accuracyM
        if (accuracy != null && accuracy > config.maxAccuracyM) {
            return progress
        }
        lastFix = fix

        val position = fix.position
        val nearest = nearestDistanceM(position)
        distanceFromRoute = nearest
        farFixes = if (nearest > config.offRouteDistanceM) farFixes + 1 else 0

        val heading = effectiveHeading(fix, previous)
        val sinceMatch = lastMatchMillis?.let { fix.timeMillis - it }
        val wide = !hasAnchor ||
            misses >= config.wideSearchAfterMisses ||
            (sinceMatch != null && sinceMatch > config.gpsGapMillis)

        val candidate = findCandidate(position, heading, wide)
        if (candidate != null) {
            distanceAlong = candidate.distanceAlongM
            segment = candidate.segment
            matchedPoint = candidate.point
            hasAnchor = true
            lastMatchMillis = fix.timeMillis
            misses = 0
            state = MatchState.MATCHED
        } else {
            misses++
            if (state != MatchState.WAITING && state != MatchState.MANUAL) state = MatchState.HELD
        }
        progress = snapshot()
        return progress
    }

    /** Moves to the maneuver point of instruction [index], e.g. when the driver taps next. */
    fun jumpToInstruction(index: Int): RouteProgress {
        val i = index.coerceIn(0, route.instructions.lastIndex)
        distanceAlong = route.maneuverDistanceM(i)
        segment = min(route.instructions[i].pathIndex, path.segmentCount - 1)
        matchedPoint = path.pointAt(distanceAlong)
        hasAnchor = true
        lastMatchMillis = lastFix?.timeMillis
        misses = 0
        state = MatchState.MANUAL
        progress = snapshot(forcedInstruction = i)
        return progress
    }

    /** Forgets all progress, as at the start of the route. */
    fun reset(): RouteProgress {
        distanceAlong = 0.0
        segment = 0
        matchedPoint = path.points.first()
        hasAnchor = false
        lastMatchMillis = null
        lastFix = null
        misses = 0
        farFixes = 0
        distanceFromRoute = null
        state = MatchState.WAITING
        progress = snapshot()
        return progress
    }

    private class Candidate(
        val segment: Int,
        val distanceAlongM: Double,
        val point: LatLon,
        val score: Double,
    )

    private fun findCandidate(position: LatLon, heading: Double?, wide: Boolean): Candidate? {
        val lo = if (wide) 0.0 else distanceAlong - config.backwardToleranceM
        val hi = if (wide) path.lengthM else distanceAlong + config.forwardWindowM
        val first = path.segmentAt(max(0.0, lo))
        val last = path.segmentAt(min(path.lengthM, hi))
        val reference = if (hasAnchor) distanceAlong else 0.0

        var best: Candidate? = null
        for (s in first..last) {
            val projection = Geo.project(position, path.points[s], path.points[s + 1])
            if (projection.distanceM > config.matchRadiusM) continue
            val along = path.distanceAlong(s, projection.fraction)
            if (along < lo || along > hi) continue
            if (heading != null && path.segmentLengthM(s) >= 1.0 &&
                Geo.bearingDifferenceDeg(heading, path.segmentBearingDeg(s)) > config.headingToleranceDeg
            ) {
                continue
            }
            val jump = along - reference
            val penalty = if (jump >= 0) jump * config.forwardJumpPenalty else -jump * config.backwardJumpPenalty
            val score = projection.distanceM + penalty
            if (best == null || score < best.score) {
                best = Candidate(s, along, projection.point, score)
            }
        }
        return best
    }

    private fun nearestDistanceM(position: LatLon): Double {
        var best = Double.MAX_VALUE
        for (s in 0 until path.segmentCount) {
            val d = Geo.project(position, path.points[s], path.points[s + 1]).distanceM
            if (d < best) best = d
        }
        return best
    }

    /** The GPS course if it can be trusted, else a course derived from the previous fix. */
    private fun effectiveHeading(fix: GpsFix, previous: GpsFix?): Double? {
        val speed = fix.speedMps
        val heading = fix.headingDeg
        if (heading != null && speed != null) {
            return if (speed >= config.headingMinSpeedMps) heading else null
        }
        if (speed != null && speed < config.headingMinSpeedMps) return null
        if (previous == null) return null
        val dt = fix.timeMillis - previous.timeMillis
        if (dt <= 0 || dt > config.derivedHeadingMaxAgeMillis) return null
        val moved = Geo.distanceM(previous.position, fix.position)
        if (moved < config.derivedHeadingMinMoveM) return null
        if (moved / (dt / 1000.0) < config.headingMinSpeedMps) return null
        return Geo.bearingDeg(previous.position, fix.position)
    }

    private fun snapshot(forcedInstruction: Int? = null): RouteProgress {
        val length = path.lengthM
        val remaining = max(0.0, length - distanceAlong)
        val lastIndex = route.instructions.lastIndex
        val endReached = hasAnchor && remaining <= config.arrivalRadiusM
        val lastIsArrive = route.instructions[lastIndex].type == ManeuverType.ARRIVE
        val current = forcedInstruction
            ?: if (endReached && lastIsArrive) lastIndex else route.instructionIndexForSegment(segment)
        val next = if (current < lastIndex) current + 1 else null
        val toNext = if (next != null) route.maneuverDistanceM(next) - distanceAlong else remaining
        return RouteProgress(
            distanceAlongM = distanceAlong,
            segmentIndex = segment,
            position = matchedPoint,
            currentInstructionIndex = current,
            nextInstructionIndex = next,
            distanceToNextManeuverM = max(0.0, toNext),
            distanceSinceManeuverM = max(0.0, distanceAlong - route.maneuverDistanceM(current)),
            remainingDistanceM = remaining,
            fractionComplete = if (length > 0) (distanceAlong / length).coerceIn(0.0, 1.0) else 0.0,
            distanceFromRouteM = distanceFromRoute,
            offRoute = farFixes >= config.offRouteFixCount,
            matchState = state,
            arrived = endReached || (current == lastIndex && lastIsArrive),
        )
    }
}
