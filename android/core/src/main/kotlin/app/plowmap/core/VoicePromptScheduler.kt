package app.plowmap.core

/** When a prompt is spoken relative to its maneuver. Later stages have higher ordinals. */
enum class PromptStage {
    /** About half a mile / 800 m ahead. */
    EARLY,

    /** About 500 ft / 150 m ahead. */
    NEAR,

    /** At the maneuver. */
    NOW,

    /** The truck left the route. */
    OFF_ROUTE,
}

/** A phrase to speak. [instructionIndex] is -1 for prompts not tied to an instruction. */
data class VoicePrompt(val instructionIndex: Int, val stage: PromptStage, val text: String)

/** Distances ahead of a maneuver at which each stage is spoken. */
data class VoiceThresholds(val earlyM: Double, val nearM: Double, val nowM: Double) {
    companion object {
        fun forUnits(units: Units): VoiceThresholds = when (units) {
            Units.IMPERIAL -> VoiceThresholds(
                earlyM = 0.5 * DistanceFormatter.METERS_PER_MILE,
                nearM = 500 * DistanceFormatter.METERS_PER_FOOT,
                nowM = 100 * DistanceFormatter.METERS_PER_FOOT,
            )
            Units.METRIC -> VoiceThresholds(earlyM = 800.0, nearM = 150.0, nowM = 30.0)
        }
    }
}

/**
 * Decides what to say and when. Each stage is spoken at most once per instruction, a stage is
 * skipped once a later one has been spoken, and the early prompt is skipped when the maneuver is
 * already close.
 */
class VoicePromptScheduler(
    private val route: NavRoute,
    private val units: Units,
    private val thresholds: VoiceThresholds = VoiceThresholds.forUnits(units),
) {
    private val spoken = HashMap<Int, PromptStage>()
    private var offRouteAnnounced = false

    /** The prompt to speak for this progress update, or null to stay quiet. */
    fun onProgress(progress: RouteProgress): VoicePrompt? {
        if (progress.offRoute) {
            if (offRouteAnnounced) return null
            offRouteAnnounced = true
            return VoicePrompt(-1, PromptStage.OFF_ROUTE, OFF_ROUTE_TEXT)
        }
        offRouteAnnounced = false

        val current = progress.currentInstructionIndex
        val upcoming = progress.nextInstructionIndex?.let { upcomingPrompt(it, progress.distanceToNextManeuverM) }
        val lateCurrent = current.takeIf {
            !hasSpoken(it, PromptStage.NOW) && progress.distanceSinceManeuverM <= LATE_WINDOW_M
        }

        val prompt = when {
            upcoming != null && upcoming.stage != PromptStage.EARLY -> {
                lateCurrent?.let { spoken[it] = PromptStage.NOW }
                upcoming
            }
            lateCurrent != null -> VoicePrompt(lateCurrent, PromptStage.NOW, nowText(lateCurrent))
            else -> upcoming
        } ?: return null

        spoken[prompt.instructionIndex] = prompt.stage
        return prompt
    }

    /** Forgets everything spoken, e.g. after the route was reloaded. */
    fun reset() {
        spoken.clear()
        offRouteAnnounced = false
    }

    private fun upcomingPrompt(index: Int, distanceM: Double): VoicePrompt? {
        val stage = when {
            distanceM <= thresholds.nowM -> PromptStage.NOW
            distanceM <= thresholds.nearM -> PromptStage.NEAR
            distanceM <= thresholds.earlyM && distanceM >= 2 * thresholds.nearM -> PromptStage.EARLY
            else -> return null
        }
        if (hasSpoken(index, stage)) return null
        val text = when (stage) {
            PromptStage.NOW -> nowText(index)
            else -> "In ${DistanceFormatter.spoken(distanceM, units)}, " +
                SpeechText.decapitalize(SpeechText.forSpeech(route.instructions[index].text))
        }
        return VoicePrompt(index, stage, text)
    }

    private fun nowText(index: Int): String = SpeechText.forSpeech(route.instructions[index].text)

    private fun hasSpoken(index: Int, stage: PromptStage): Boolean {
        val done = spoken[index] ?: return false
        return done >= stage
    }

    companion object {
        const val OFF_ROUTE_TEXT = "Off route. Return to the highlighted street."

        /** A missed "now" prompt is still spoken this far past the maneuver. */
        const val LATE_WINDOW_M = 50.0
    }
}

/** Turns instruction text written for the screen into text that speech engines read well. */
object SpeechText {
    private val streetSuffixes = mapOf(
        "St" to "Street",
        "Rd" to "Road",
        "Ave" to "Avenue",
        "Dr" to "Drive",
        "Ln" to "Lane",
        "Blvd" to "Boulevard",
        "Ct" to "Court",
        "Pl" to "Place",
        "Hwy" to "Highway",
        "Pkwy" to "Parkway",
        "Cir" to "Circle",
        "Ter" to "Terrace",
        "Sq" to "Square",
        "Rte" to "Route",
        "Tpke" to "Turnpike",
    )

    // A suffix not followed by a capitalised word, so "St Marys Rd" keeps its "St".
    private val suffixRegex =
        Regex("\\b(${streetSuffixes.keys.joinToString("|")})\\b\\.?(?!\\s+[A-Z])")

    private val distanceRegex = Regex("(\\d+(?:\\.\\d+)?)\\s?(mi|ft|km|m)\\b")

    private val unitWords = mapOf(
        "mi" to ("mile" to "miles"),
        "ft" to ("foot" to "feet"),
        "km" to ("kilometre" to "kilometres"),
        "m" to ("metre" to "metres"),
    )

    fun forSpeech(text: String): String {
        val withDistances = distanceRegex.replace(text) { match ->
            val number = match.groupValues[1]
            val words = unitWords.getValue(match.groupValues[2])
            val word = if (number.toDoubleOrNull() == 1.0) words.first else words.second
            "$number $word"
        }
        return suffixRegex.replace(withDistances) { match ->
            streetSuffixes.getValue(match.groupValues[1])
        }
    }

    /** Lower-cases the first letter unless the first word is an acronym ("DPW"). */
    fun decapitalize(text: String): String {
        if (text.length < 2 || !text[0].isUpperCase() || !text[1].isLowerCase()) return text
        return text[0].lowercaseChar() + text.substring(1)
    }
}
