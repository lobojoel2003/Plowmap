package app.plowmap.core

import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Formats distances the way drivers read and hear them.
 *
 * Imperial: feet rounded to 50 ft below 0.1 mi, otherwise miles with one decimal.
 * Metric: metres rounded to 10 m below 1 km, otherwise kilometres with one decimal.
 */
object DistanceFormatter {
    const val METERS_PER_FOOT = 0.3048
    const val METERS_PER_MILE = 1609.344
    private const val FEET_PER_TENTH_MILE = 528.0

    enum class DistanceUnit(val short: String, val singular: String, val plural: String) {
        FEET("ft", "foot", "feet"),
        MILES("mi", "mile", "miles"),
        METRES("m", "metre", "metres"),
        KILOMETRES("km", "kilometre", "kilometres"),
    }

    /** A rounded distance: [value] in [unit], shown with [decimals] decimal places. */
    data class Rounded(val value: Double, val decimals: Int, val unit: DistanceUnit) {
        val number: String get() = String.format(Locale.US, "%.${decimals}f", value)
    }

    fun round(distanceM: Double, units: Units): Rounded {
        val d = max(0.0, if (distanceM.isNaN()) 0.0 else distanceM)
        return when (units) {
            Units.IMPERIAL -> {
                val feet = d / METERS_PER_FOOT
                val roundedFeet = (feet / 50.0).roundToLong() * 50.0
                if (feet < FEET_PER_TENTH_MILE && roundedFeet < FEET_PER_TENTH_MILE) {
                    Rounded(roundedFeet, 0, DistanceUnit.FEET)
                } else {
                    Rounded(roundTenths(d / METERS_PER_MILE), 1, DistanceUnit.MILES)
                }
            }
            Units.METRIC -> {
                val roundedMetres = (d / 10.0).roundToLong() * 10.0
                if (roundedMetres < 1000.0) {
                    Rounded(roundedMetres, 0, DistanceUnit.METRES)
                } else {
                    Rounded(roundTenths(d / 1000.0), 1, DistanceUnit.KILOMETRES)
                }
            }
        }
    }

    /** Short form for the screen, e.g. `500 ft`, `0.4 mi`, `350 m`, `1.2 km`. */
    fun format(distanceM: Double, units: Units): String {
        val r = round(distanceM, units)
        return "${r.number} ${r.unit.short}"
    }

    /** Long form for speech, e.g. `500 feet`, `0.4 miles`, `1 mile`, `350 metres`. */
    fun spoken(distanceM: Double, units: Units): String {
        val r = round(distanceM, units)
        val whole = r.value == Math.rint(r.value)
        val number = if (whole) r.value.roundToLong().toString() else r.number
        val word = if (whole && r.value == 1.0) r.unit.singular else r.unit.plural
        return "$number $word"
    }

    private fun roundTenths(value: Double): Double = (value * 10.0).roundToLong() / 10.0
}

/** Formats remaining durations, e.g. `45 min` or `2 h 05 min`. */
object DurationFormatter {
    fun format(minutes: Double): String {
        if (minutes.isNaN() || minutes < 0.5) return "<1 min"
        val total = minutes.roundToLong()
        val hours = total / 60
        val mins = total % 60
        return if (hours == 0L) "$mins min" else String.format(Locale.US, "%d h %02d min", hours, mins)
    }
}
