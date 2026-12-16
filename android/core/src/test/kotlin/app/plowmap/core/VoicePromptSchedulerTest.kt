package app.plowmap.core

import app.plowmap.core.TestRoutes.fixAlong
import app.plowmap.core.TestRoutes.instruction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 1 km north on Elm St, left onto Oak St for 1 km, arrive. Turn at point 20, end at 40. */
private fun testRoute() = NavRoute(
    path = TestRoutes.polyline(TestRoutes.depot, listOf(0.0 to 1000.0, 270.0 to 1000.0)),
    instructions = listOf(
        instruction(ManeuverType.DEPART, 0, "Leave DPW Garage heading north on Elm St and plow 0.6 mi", plow = true),
        instruction(ManeuverType.TURN, 20, "Turn left onto Oak St and plow 0.6 mi", plow = true, modifier = ManeuverModifier.LEFT),
        instruction(ManeuverType.ARRIVE, 40, "Arrive at DPW Garage", plow = false),
    ),
)

/** Drives [testRoute] with a fix every two seconds and collects the prompts. */
private class Drive(units: Units) {
    private val route = testRoute()
    private val tracker = RouteProgressTracker(route)
    private val scheduler = VoicePromptScheduler(route, units)
    private var t = 0L

    fun at(distanceM: Double): VoicePrompt? {
        t += 2_000
        return scheduler.onProgress(tracker.update(fixAlong(route, distanceM, t)))
    }
}

class VoicePromptSchedulerTest {

    @Test
    fun `imperial prompts are spoken once each at the right distances`() {
        val drive = Drive(Units.IMPERIAL)

        val depart = drive.at(0.0)!!
        assertEquals(PromptStage.NOW, depart.stage)
        assertEquals(0, depart.instructionIndex)
        assertEquals("Leave DPW Garage heading north on Elm Street and plow 0.6 miles", depart.text)

        assertNull(drive.at(100.0))

        val early = drive.at(250.0)!!
        assertEquals(PromptStage.EARLY, early.stage)
        assertEquals(1, early.instructionIndex)
        assertEquals("In 0.5 miles, turn left onto Oak Street and plow 0.6 miles", early.text)
        assertNull(drive.at(300.0))
        assertNull(drive.at(700.0))

        val near = drive.at(860.0)!!
        assertEquals(PromptStage.NEAR, near.stage)
        assertEquals("In 450 feet, turn left onto Oak Street and plow 0.6 miles", near.text)
        assertNull(drive.at(900.0))

        val now = drive.at(980.0)!!
        assertEquals(PromptStage.NOW, now.stage)
        assertEquals("Turn left onto Oak Street and plow 0.6 miles", now.text)

        assertNull(drive.at(1020.0))
        assertNull(drive.at(1100.0))
    }

    @Test
    fun `metric prompts use metres`() {
        val drive = Drive(Units.METRIC)
        drive.at(0.0)
        val early = drive.at(250.0)!!
        assertEquals("In 750 metres, turn left onto Oak Street and plow 0.6 miles", early.text)
        val near = drive.at(860.0)!!
        assertEquals("In 140 metres, turn left onto Oak Street and plow 0.6 miles", near.text)
    }

    @Test
    fun `early prompt is skipped when the maneuver is already close`() {
        val drive = Drive(Units.IMPERIAL)
        val first = drive.at(900.0)!!
        assertEquals(PromptStage.NEAR, first.stage)
        assertEquals("In 350 feet, turn left onto Oak Street and plow 0.6 miles", first.text)
        assertNull(drive.at(905.0))
    }

    @Test
    fun `a missed maneuver prompt is spoken just after passing it`() {
        val drive = Drive(Units.IMPERIAL)
        drive.at(0.0)
        drive.at(860.0)
        val late = drive.at(1030.0)!!
        assertEquals(PromptStage.NOW, late.stage)
        assertEquals(1, late.instructionIndex)
        assertNull(drive.at(1040.0))
    }

    @Test
    fun `arrival is announced at the end`() {
        val drive = Drive(Units.IMPERIAL)
        drive.at(0.0)
        drive.at(1100.0)
        drive.at(1500.0)
        drive.at(1850.0)
        val arrive = drive.at(1990.0)!!
        assertEquals(2, arrive.instructionIndex)
        assertEquals("Arrive at DPW Garage", arrive.text)
    }

    @Test
    fun `off route is announced once per excursion`() {
        val route = testRoute()
        val scheduler = VoicePromptScheduler(route, Units.IMPERIAL)
        val on = RouteProgressTracker(route).progress
            .copy(distanceSinceManeuverM = 100.0, distanceToNextManeuverM = 900.0)
        val off = on.copy(offRoute = true)

        val first = scheduler.onProgress(off)!!
        assertEquals(PromptStage.OFF_ROUTE, first.stage)
        assertEquals(VoicePromptScheduler.OFF_ROUTE_TEXT, first.text)
        assertNull(scheduler.onProgress(off))
        assertNull(scheduler.onProgress(on))
        assertEquals(PromptStage.OFF_ROUTE, scheduler.onProgress(off)!!.stage)

        scheduler.reset()
        assertEquals(PromptStage.OFF_ROUTE, scheduler.onProgress(off)!!.stage)
    }

    @Test
    fun `speech text expands abbreviations`() {
        assertEquals(
            "Turn left onto Elm Street and plow 0.4 miles",
            SpeechText.forSpeech("Turn left onto Elm St and plow 0.4 mi"),
        )
        assertEquals(
            "Leave DPW Garage heading north on Mill Street, blade up",
            SpeechText.forSpeech("Leave DPW Garage heading north on Mill St, blade up"),
        )
        assertEquals("Turn right onto St Marys Road", SpeechText.forSpeech("Turn right onto St Marys Rd"))
        assertEquals("Plow 1 mile, then 500 feet and 2.5 kilometres", SpeechText.forSpeech("Plow 1 mi, then 500 ft and 2.5 km"))
        assertEquals("Take Route 9 for 300 metres", SpeechText.forSpeech("Take Rte 9 for 300 m"))
        assertEquals("Pine Street. Then plow", SpeechText.forSpeech("Pine St. Then plow"))
    }

    @Test
    fun `decapitalize keeps acronyms`() {
        assertEquals("turn left", SpeechText.decapitalize("Turn left"))
        assertEquals("DPW Garage", SpeechText.decapitalize("DPW Garage"))
        assertEquals("", SpeechText.decapitalize(""))
    }
}
