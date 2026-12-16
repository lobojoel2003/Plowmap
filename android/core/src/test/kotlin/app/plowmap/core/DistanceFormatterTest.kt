package app.plowmap.core

import org.junit.Assert.assertEquals
import org.junit.Test

class DistanceFormatterTest {

    private fun imperial(m: Double) = DistanceFormatter.format(m, Units.IMPERIAL)
    private fun metric(m: Double) = DistanceFormatter.format(m, Units.METRIC)

    @Test
    fun `imperial uses feet in steps of 50 below a tenth of a mile`() {
        assertEquals("0 ft", imperial(0.0))
        assertEquals("0 ft", imperial(-3.0))
        assertEquals("100 ft", imperial(30.0))
        assertEquals("500 ft", imperial(152.4))
        assertEquals("500 ft", imperial(158.0))
    }

    @Test
    fun `imperial switches to miles with one decimal`() {
        assertEquals("0.1 mi", imperial(160.5))
        assertEquals("0.1 mi", imperial(170.0))
        assertEquals("0.4 mi", imperial(643.7))
        assertEquals("1.0 mi", imperial(1609.344))
        assertEquals("12.4 mi", imperial(20_000.0))
    }

    @Test
    fun `metric uses metres in steps of 10 below a kilometre`() {
        assertEquals("0 m", metric(4.0))
        assertEquals("350 m", metric(347.0))
        assertEquals("990 m", metric(994.0))
        assertEquals("1.0 km", metric(996.0))
        assertEquals("1.2 km", metric(1234.0))
        assertEquals("31.2 km", metric(31_200.0))
    }

    @Test
    fun `spoken forms use whole words`() {
        assertEquals("500 feet", DistanceFormatter.spoken(152.4, Units.IMPERIAL))
        assertEquals("0 feet", DistanceFormatter.spoken(0.0, Units.IMPERIAL))
        assertEquals("0.4 miles", DistanceFormatter.spoken(643.7, Units.IMPERIAL))
        assertEquals("1 mile", DistanceFormatter.spoken(1609.344, Units.IMPERIAL))
        assertEquals("2 miles", DistanceFormatter.spoken(3218.7, Units.IMPERIAL))
        assertEquals("350 metres", DistanceFormatter.spoken(350.0, Units.METRIC))
        assertEquals("1 kilometre", DistanceFormatter.spoken(1000.0, Units.METRIC))
        assertEquals("1.5 kilometres", DistanceFormatter.spoken(1500.0, Units.METRIC))
    }

    @Test
    fun `durations`() {
        assertEquals("<1 min", DurationFormatter.format(0.2))
        assertEquals("<1 min", DurationFormatter.format(Double.NaN))
        assertEquals("45 min", DurationFormatter.format(45.4))
        assertEquals("2 h 05 min", DurationFormatter.format(125.0))
        assertEquals("3 h 03 min", DurationFormatter.format(182.5))
    }

    @Test
    fun `units parse leniently`() {
        assertEquals(Units.METRIC, Units.parse("metric"))
        assertEquals(Units.METRIC, Units.parse("METRIC"))
        assertEquals(Units.IMPERIAL, Units.parse("imperial"))
        assertEquals(Units.IMPERIAL, Units.parse(null))
        assertEquals(Units.IMPERIAL, Units.parse("furlongs"))
    }
}
