package app.plowmap.driver.data

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** JSON settings for the Plowmap API: tolerant of fields added by newer servers. */
@OptIn(ExperimentalSerializationApi::class)
val PlowmapJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
    encodeDefaults = true
}

const val DEFAULT_ROUTE_COLOR = "#2f80ed"

@Serializable
data class TownDto(
    val name: String = "",
    val units: String = "imperial",
)

@Serializable
data class TruckDto(
    val id: Long,
    val name: String,
    val size: String = "medium",
)

@Serializable
data class TrucksResponse(
    val town: TownDto? = null,
    val trucks: List<TruckDto> = emptyList(),
)

@Serializable
data class LoginRequest(
    @SerialName("truck_id") val truckId: Long,
    val pin: String,
)

@Serializable
data class LoginResponse(
    val token: String,
    val truck: TruckDto,
    @SerialName("expires_at") val expiresAt: String? = null,
)

@Serializable
data class PlanDto(
    val id: Long,
    val name: String = "",
    @SerialName("published_at") val publishedAt: String? = null,
)

@Serializable
data class RouteStatsDto(
    @SerialName("duration_min") val durationMin: Double = 0.0,
    @SerialName("plow_km") val plowKm: Double = 0.0,
    @SerialName("deadhead_km") val deadheadKm: Double = 0.0,
    @SerialName("salt_kg") val saltKg: Double = 0.0,
    val refills: Int = 0,
    val streets: Int = 0,
)

@Serializable
data class InstructionDto(
    val index: Int = 0,
    val type: String = "",
    val modifier: String? = null,
    val text: String = "",
    val name: String? = null,
    @SerialName("distance_m") val distanceM: Double = 0.0,
    val plow: Boolean = false,
    @SerialName("path_index") val pathIndex: Int = 0,
    val location: List<Double>? = null,
)

@Serializable
data class RouteDto(
    val id: Long,
    val number: Int = 0,
    val color: String = DEFAULT_ROUTE_COLOR,
    val stats: RouteStatsDto? = null,
    val path: List<List<Double>> = emptyList(),
    val instructions: List<InstructionDto> = emptyList(),
)

@Serializable
data class StormDto(
    val id: Long,
    val name: String = "",
    @SerialName("started_at") val startedAt: String? = null,
)

@Serializable
data class RouteResponse(
    val plan: PlanDto? = null,
    val truck: TruckDto? = null,
    val route: RouteDto,
    val bbox: List<Double>? = null,
    @SerialName("style_url") val styleUrl: String? = null,
    val storm: StormDto? = null,
    val units: String = "imperial",
)

/** One GPS breadcrumb, as queued on disk and sent to `POST /api/driver/positions`. */
@Serializable
data class PositionPoint(
    val lat: Double,
    val lon: Double,
    val ts: String,
    @SerialName("speed_mps") val speedMps: Double? = null,
    @SerialName("heading_deg") val headingDeg: Double? = null,
    @SerialName("accuracy_m") val accuracyM: Double? = null,
    @SerialName("plow_down") val plowDown: Boolean,
)

@Serializable
data class PositionsRequest(
    val points: List<PositionPoint>,
)

@Serializable
data class PlowedStreetDto(
    @SerialName("street_id") val streetId: Long? = null,
    val name: String? = null,
)

@Serializable
data class PositionsResponse(
    val accepted: Int = 0,
    val plowed: List<PlowedStreetDto> = emptyList(),
)

@Serializable
data class ErrorDto(
    val message: String? = null,
)
