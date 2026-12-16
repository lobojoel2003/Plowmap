package app.plowmap.driver.ui

import app.plowmap.core.LatLon
import app.plowmap.core.ManeuverIcon
import app.plowmap.driver.data.LoadedRoute
import app.plowmap.driver.map.OfflineMapState
import app.plowmap.driver.tracking.TrackingStatus

/** Everything the screens show. */
data class DriverUiState(
    val signedIn: Boolean,
    val login: LoginUiState,
    val route: RouteUiState,
    /** e.g. `v1.0.0 (build 42)`. */
    val versionLabel: String,
)

data class TruckOption(val id: Long, val name: String, val size: String)

data class LoginUiState(
    val serverUrl: String,
    val townName: String? = null,
    val trucks: List<TruckOption> = emptyList(),
    val trucksLoaded: Boolean = false,
    val selectedTruckId: Long? = null,
    val pin: String = "",
    val loadingTrucks: Boolean = false,
    val signingIn: Boolean = false,
    val error: String? = null,
    /** Shown above the form, e.g. after the server ended the session. */
    val notice: String? = null,
)

data class RouteUiState(
    val truckName: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val loaded: LoadedRoute? = null,
    val streetsGeoJson: String? = null,
    /** Set when the route came from disk because the server could not be reached. */
    val savedRouteNotice: String? = null,
    val nav: NavigationUi? = null,
    val bladeDown: Boolean = false,
    /** The driver flipped the blade against the plan; cleared at the next instruction. */
    val bladeOverridden: Boolean = false,
    val followCamera: Boolean = true,
    val voiceEnabled: Boolean = true,
    val voiceAvailable: Boolean = true,
    val tracking: TrackingStatus = TrackingStatus(),
    val locationPermissionDenied: Boolean = false,
    val offlineMap: OfflineMapState = OfflineMapState.Idle,
)

/** The navigation banner and progress, ready to display. */
data class NavigationUi(
    val instructionIndex: Int,
    val instructionCount: Int,
    val maneuverIcon: ManeuverIcon,
    /** Distance to the maneuver, e.g. `500 ft`; empty once the route is complete. */
    val distanceLabel: String,
    val instructionText: String,
    val thenIcon: ManeuverIcon?,
    val thenText: String?,
    val currentStreet: String?,
    val distanceAlongM: Double,
    val percentComplete: Int,
    val remainingTimeLabel: String,
    val remainingDistanceLabel: String,
    val maneuverPoint: LatLon?,
    val offRoute: Boolean,
    val arrived: Boolean,
    val canGoBack: Boolean,
    val canGoForward: Boolean,
)
