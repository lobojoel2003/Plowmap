package app.plowmap.core

/** Measurement system the town uses for distances shown and spoken to drivers. */
enum class Units {
    IMPERIAL,
    METRIC,
    ;

    companion object {
        fun parse(value: String?): Units =
            if (value.equals("metric", ignoreCase = true)) METRIC else IMPERIAL
    }
}

/** Instruction `type` values of the driver API. */
enum class ManeuverType(val wireName: String) {
    DEPART("depart"),
    TURN("turn"),
    CONTINUE("continue"),
    UTURN("uturn"),
    BLADE_DOWN("blade_down"),
    BLADE_UP("blade_up"),
    REFILL("refill"),
    ARRIVE("arrive"),
    UNKNOWN(""),
    ;

    companion object {
        fun parse(value: String?): ManeuverType {
            val key = value?.trim()?.lowercase() ?: return UNKNOWN
            return entries.firstOrNull { it != UNKNOWN && it.wireName == key } ?: UNKNOWN
        }
    }
}

/** Instruction `modifier` values of the driver API. */
enum class ManeuverModifier(val wireName: String) {
    LEFT("left"),
    RIGHT("right"),
    SLIGHT_LEFT("slight left"),
    SLIGHT_RIGHT("slight right"),
    SHARP_LEFT("sharp left"),
    SHARP_RIGHT("sharp right"),
    STRAIGHT("straight"),
    UTURN("uturn"),
    NONE(""),
    ;

    companion object {
        fun parse(value: String?): ManeuverModifier {
            val key = value?.trim()?.lowercase()?.replace('_', ' ')?.replace('-', ' ') ?: return NONE
            return entries.firstOrNull { it != NONE && it.wireName == key } ?: NONE
        }
    }
}

/**
 * One maneuver of a plow route. It happens at `path[pathIndex]` and covers the path up to the
 * next instruction's maneuver; [plow] is the blade state along that stretch.
 */
data class NavInstruction(
    val index: Int,
    val type: ManeuverType,
    val modifier: ManeuverModifier,
    val text: String,
    val streetName: String?,
    val distanceM: Double,
    val plow: Boolean,
    val pathIndex: Int,
    val location: LatLon? = null,
) {
    val icon: ManeuverIcon get() = ManeuverIcon.of(type, modifier)
}

/**
 * A route ready for navigation: the path plus instructions sorted by position, with indexes
 * renumbered to match their position in [instructions].
 */
class NavRoute(
    path: List<LatLon>,
    instructions: List<NavInstruction>,
    /** Planned duration of the whole route from the solver, if known. */
    val durationMin: Double? = null,
) {
    val path: RoutePath = RoutePath(path)

    val instructions: List<NavInstruction>

    init {
        val maxIndex = this.path.points.lastIndex
        val sorted = instructions
            .map { it.copy(pathIndex = it.pathIndex.coerceIn(0, maxIndex)) }
            .sortedBy { it.pathIndex }
        val normalized = sorted.ifEmpty {
            listOf(
                NavInstruction(
                    index = 0,
                    type = ManeuverType.DEPART,
                    modifier = ManeuverModifier.NONE,
                    text = "Follow the highlighted route",
                    streetName = null,
                    distanceM = this.path.lengthM,
                    plow = false,
                    pathIndex = 0,
                ),
            )
        }
        this.instructions = normalized.mapIndexed { i, instruction -> instruction.copy(index = i) }
    }

    private val maneuverDistances = DoubleArray(this.instructions.size) { i ->
        this.path.distanceAtPoint(this.instructions[i].pathIndex)
    }

    val lengthM: Double get() = path.lengthM

    /** Distance along the path at which instruction [index] happens. */
    fun maneuverDistanceM(index: Int): Double = maneuverDistances[index]

    /** Distance along the path at which the stretch of instruction [index] ends. */
    fun stretchEndM(index: Int): Double =
        if (index + 1 < instructions.size) maneuverDistances[index + 1] else path.lengthM

    /** The last instruction whose maneuver point is at or before the start of [segment]. */
    fun instructionIndexForSegment(segment: Int): Int {
        var lo = 0
        var hi = instructions.lastIndex
        if (instructions[0].pathIndex > segment) return 0
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (instructions[mid].pathIndex <= segment) lo = mid else hi = mid - 1
        }
        return lo
    }
}
