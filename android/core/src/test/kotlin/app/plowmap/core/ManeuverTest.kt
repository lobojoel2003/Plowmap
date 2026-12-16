package app.plowmap.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ManeuverTest {

    @Test
    fun `types parse from the API names`() {
        assertEquals(ManeuverType.DEPART, ManeuverType.parse("depart"))
        assertEquals(ManeuverType.BLADE_DOWN, ManeuverType.parse("blade_down"))
        assertEquals(ManeuverType.BLADE_UP, ManeuverType.parse(" BLADE_UP "))
        assertEquals(ManeuverType.REFILL, ManeuverType.parse("refill"))
        assertEquals(ManeuverType.UNKNOWN, ManeuverType.parse("teleport"))
        assertEquals(ManeuverType.UNKNOWN, ManeuverType.parse(null))
        assertEquals(ManeuverType.UNKNOWN, ManeuverType.parse(""))
    }

    @Test
    fun `modifiers parse with spaces, underscores or hyphens`() {
        assertEquals(ManeuverModifier.SLIGHT_LEFT, ManeuverModifier.parse("slight left"))
        assertEquals(ManeuverModifier.SHARP_RIGHT, ManeuverModifier.parse("sharp_right"))
        assertEquals(ManeuverModifier.SLIGHT_RIGHT, ManeuverModifier.parse("Slight-Right"))
        assertEquals(ManeuverModifier.UTURN, ManeuverModifier.parse("uturn"))
        assertEquals(ManeuverModifier.NONE, ManeuverModifier.parse(null))
        assertEquals(ManeuverModifier.NONE, ManeuverModifier.parse("sideways"))
    }

    @Test
    fun `icons follow type first, then modifier`() {
        assertEquals(ManeuverIcon.DEPART, ManeuverIcon.of(ManeuverType.DEPART, ManeuverModifier.NONE))
        assertEquals(ManeuverIcon.LEFT, ManeuverIcon.of(ManeuverType.TURN, ManeuverModifier.LEFT))
        assertEquals(ManeuverIcon.SHARP_RIGHT, ManeuverIcon.of(ManeuverType.TURN, ManeuverModifier.SHARP_RIGHT))
        assertEquals(ManeuverIcon.SLIGHT_LEFT, ManeuverIcon.of(ManeuverType.CONTINUE, ManeuverModifier.SLIGHT_LEFT))
        assertEquals(ManeuverIcon.STRAIGHT, ManeuverIcon.of(ManeuverType.CONTINUE, ManeuverModifier.STRAIGHT))
        assertEquals(ManeuverIcon.UTURN, ManeuverIcon.of(ManeuverType.UTURN, ManeuverModifier.UTURN))
        assertEquals(ManeuverIcon.UTURN, ManeuverIcon.of(ManeuverType.TURN, ManeuverModifier.UTURN))
        assertEquals(ManeuverIcon.BLADE_DOWN, ManeuverIcon.of(ManeuverType.BLADE_DOWN, ManeuverModifier.NONE))
        assertEquals(ManeuverIcon.BLADE_UP, ManeuverIcon.of(ManeuverType.BLADE_UP, ManeuverModifier.NONE))
        assertEquals(ManeuverIcon.REFILL, ManeuverIcon.of(ManeuverType.REFILL, ManeuverModifier.NONE))
        assertEquals(ManeuverIcon.ARRIVE, ManeuverIcon.of(ManeuverType.ARRIVE, ManeuverModifier.NONE))
        assertEquals(ManeuverIcon.RIGHT, ManeuverIcon.of(ManeuverType.UNKNOWN, ManeuverModifier.RIGHT))
        assertEquals(ManeuverIcon.STRAIGHT, ManeuverIcon.of(ManeuverType.UNKNOWN, ManeuverModifier.NONE))
    }
}
