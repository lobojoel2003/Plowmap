package app.plowmap.core

/** The arrow or symbol drawn for a maneuver. */
enum class ManeuverIcon {
    DEPART,
    STRAIGHT,
    SLIGHT_LEFT,
    LEFT,
    SHARP_LEFT,
    SLIGHT_RIGHT,
    RIGHT,
    SHARP_RIGHT,
    UTURN,
    BLADE_DOWN,
    BLADE_UP,
    REFILL,
    ARRIVE,
    ;

    companion object {
        fun of(type: ManeuverType, modifier: ManeuverModifier): ManeuverIcon = when (type) {
            ManeuverType.DEPART -> DEPART
            ManeuverType.UTURN -> UTURN
            ManeuverType.BLADE_DOWN -> BLADE_DOWN
            ManeuverType.BLADE_UP -> BLADE_UP
            ManeuverType.REFILL -> REFILL
            ManeuverType.ARRIVE -> ARRIVE
            ManeuverType.TURN, ManeuverType.CONTINUE, ManeuverType.UNKNOWN -> fromModifier(modifier)
        }

        private fun fromModifier(modifier: ManeuverModifier): ManeuverIcon = when (modifier) {
            ManeuverModifier.LEFT -> LEFT
            ManeuverModifier.RIGHT -> RIGHT
            ManeuverModifier.SLIGHT_LEFT -> SLIGHT_LEFT
            ManeuverModifier.SLIGHT_RIGHT -> SLIGHT_RIGHT
            ManeuverModifier.SHARP_LEFT -> SHARP_LEFT
            ManeuverModifier.SHARP_RIGHT -> SHARP_RIGHT
            ManeuverModifier.UTURN -> UTURN
            ManeuverModifier.STRAIGHT, ManeuverModifier.NONE -> STRAIGHT
        }
    }
}
