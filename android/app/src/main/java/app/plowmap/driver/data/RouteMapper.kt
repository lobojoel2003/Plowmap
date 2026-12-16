package app.plowmap.driver.data

import app.plowmap.core.GeoBounds
import app.plowmap.core.LatLon
import app.plowmap.core.ManeuverModifier
import app.plowmap.core.ManeuverType
import app.plowmap.core.NavInstruction
import app.plowmap.core.NavRoute
import app.plowmap.core.Units

/** A route ready to drive, plus what the screen shows about it. */
class LoadedRoute(
    val route: NavRoute,
    val routeId: Long,
    val routeNumber: Int,
    /** Route colour as `#rrggbb`. */
    val color: String,
    val planId: Long?,
    val planName: String?,
    val stormName: String?,
    val units: Units,
    val styleUrl: String?,
    val bounds: GeoBounds,
    val stats: RouteStatsDto?,
)

/** The route has no usable geometry. */
class InvalidRouteException(message: String) : IllegalArgumentException(message)

object RouteMapper {
    private val HEX_COLOR = Regex("^#([0-9a-fA-F]{6})$")
    private const val HEX_DIGITS = "0123456789abcdef"

    fun toLoadedRoute(response: RouteResponse): LoadedRoute {
        val dto = response.route
        // Instructions point into the path by index, so one bad coordinate invalidates the route.
        val path = dto.path.map { toLatLon(it) ?: throw InvalidRouteException("Route ${dto.id} has an invalid coordinate") }
        if (path.size < 2) throw InvalidRouteException("Route ${dto.id} has no path")
        val instructions = dto.instructions.map { instruction ->
            NavInstruction(
                index = instruction.index,
                type = ManeuverType.parse(instruction.type),
                modifier = ManeuverModifier.parse(instruction.modifier),
                text = instruction.text.ifBlank { instruction.name.orEmpty() },
                streetName = instruction.name?.takeIf { it.isNotBlank() },
                distanceM = instruction.distanceM,
                plow = instruction.plow,
                pathIndex = instruction.pathIndex,
                location = instruction.location?.let(::toLatLon),
            )
        }
        val route = NavRoute(path, instructions, dto.stats?.durationMin?.takeIf { it > 0 })
        val bounds = GeoBounds.fromArray(response.bbox) ?: GeoBounds.of(path)
        return LoadedRoute(
            route = route,
            routeId = dto.id,
            routeNumber = dto.number,
            color = normalizeColor(dto.color),
            planId = response.plan?.id,
            planName = response.plan?.name?.takeIf { it.isNotBlank() },
            stormName = response.storm?.name?.takeIf { it.isNotBlank() },
            units = Units.parse(response.units),
            styleUrl = response.styleUrl?.takeIf { it.isNotBlank() },
            bounds = bounds,
            stats = dto.stats,
        )
    }

    /** `#RGB`, `#RRGGBB` or anything else (falls back to the default route blue) to `#rrggbb`. */
    fun normalizeColor(value: String?): String {
        val v = value?.trim().orEmpty()
        if (HEX_COLOR.matches(v)) return v.lowercase()
        if (v.length == 4 && v[0] == '#' && v.drop(1).all { it.lowercaseChar() in HEX_DIGITS }) {
            return "#" + v.drop(1).map { "$it$it" }.joinToString("").lowercase()
        }
        return DEFAULT_ROUTE_COLOR
    }

    private fun toLatLon(coordinate: List<Double>): LatLon? {
        if (coordinate.size < 2) return null
        val lon = coordinate[0]
        val lat = coordinate[1]
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return LatLon(lat, lon)
    }
}
