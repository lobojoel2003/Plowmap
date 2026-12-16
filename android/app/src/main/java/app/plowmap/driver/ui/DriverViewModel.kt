package app.plowmap.driver.ui

import android.app.Application
import android.text.format.DateUtils
import android.util.Log
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.plowmap.core.DistanceFormatter
import app.plowmap.core.DurationFormatter
import app.plowmap.core.GpsFix
import app.plowmap.core.RouteProgress
import app.plowmap.core.RouteProgressTracker
import app.plowmap.core.RouteTimeEstimator
import app.plowmap.core.VoicePromptScheduler
import app.plowmap.driver.BuildConfig
import app.plowmap.driver.R
import app.plowmap.driver.data.ApiException
import app.plowmap.driver.data.InvalidServerUrlException
import app.plowmap.driver.data.LoadedRoute
import app.plowmap.driver.data.Network
import app.plowmap.driver.data.PlowmapApi
import app.plowmap.driver.data.RouteCache
import app.plowmap.driver.data.RouteMapper
import app.plowmap.driver.data.RouteResponse
import app.plowmap.driver.data.Session
import app.plowmap.driver.data.SessionStore
import app.plowmap.driver.map.OfflineMapDownloader
import app.plowmap.driver.tracking.TrackingRepository
import app.plowmap.driver.tracking.TrackingService
import app.plowmap.driver.tracking.TrackingStatus
import app.plowmap.driver.tracking.TruckPosition
import app.plowmap.driver.voice.VoiceGuide
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

/** Drives both screens: sign-in, route loading, navigation, blade state, voice and tracking. */
class DriverViewModel(application: Application) : AndroidViewModel(application), RouteActions {

    private val app: Application = application
    private val session = SessionStore(application)
    private val api: PlowmapApi = Network.api
    private val cache = RouteCache(File(application.filesDir, "routes"))
    private val voice = VoiceGuide(application)
    private val offlineMaps = OfflineMapDownloader(application)

    private val mutableState = MutableStateFlow(initialState())
    val state: StateFlow<DriverUiState> = mutableState.asStateFlow()

    private var tracker: RouteProgressTracker? = null
    private var scheduler: VoicePromptScheduler? = null
    private var estimator: RouteTimeEstimator? = null
    private var bladeOverride: Boolean? = null
    private var trucksJob: Job? = null
    private var routeJob: Job? = null

    init {
        voice.enabled = session.voiceEnabled
        viewModelScope.launch { TrackingRepository.positions.collect { onPosition(it) } }
        viewModelScope.launch { TrackingRepository.status.collect { onTrackingStatus(it) } }
        viewModelScope.launch { offlineMaps.state.collect { map -> updateRoute { it.copy(offlineMap = map) } } }
        if (mutableState.value.signedIn) loadRoute() else loadTrucks()
    }

    // region Sign-in

    fun onServerUrlChange(value: String) = updateLogin { it.copy(serverUrl = value, error = null) }

    fun onPinChange(value: String) =
        updateLogin { it.copy(pin = value.filter(Char::isDigit).take(MAX_PIN_LENGTH), error = null) }

    fun onTruckSelected(id: Long) = updateLogin { it.copy(selectedTruckId = id, error = null) }

    /** Loads the truck list from the server address in the form. */
    fun loadTrucks() {
        val url = PlowmapApi.normalizeServerUrl(mutableState.value.login.serverUrl)
        if (url.isEmpty()) {
            updateLogin { it.copy(error = string(R.string.error_server_url)) }
            return
        }
        session.serverUrl = url
        trucksJob?.cancel()
        updateLogin { it.copy(serverUrl = url, loadingTrucks = true, error = null) }
        trucksJob = viewModelScope.launch {
            try {
                val response = api.trucks(url)
                val options = response.trucks.map { TruckOption(it.id, it.name, it.size) }
                updateLogin { login ->
                    val kept = login.selectedTruckId?.takeIf { id -> options.any { it.id == id } }
                    login.copy(
                        trucks = options,
                        trucksLoaded = true,
                        townName = response.town?.name?.takeIf { it.isNotBlank() },
                        selectedTruckId = kept ?: options.singleOrNull()?.id,
                        loadingTrucks = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateLogin { it.copy(loadingTrucks = false, error = describe(e)) }
            }
        }
    }

    fun signIn() {
        val login = mutableState.value.login
        if (login.signingIn) return
        val truckId = login.selectedTruckId
        if (truckId == null) {
            updateLogin { it.copy(error = string(R.string.error_pick_truck)) }
            return
        }
        if (login.pin.isBlank()) {
            updateLogin { it.copy(error = string(R.string.error_enter_pin)) }
            return
        }
        val url = PlowmapApi.normalizeServerUrl(login.serverUrl)
        if (url.isEmpty()) {
            updateLogin { it.copy(error = string(R.string.error_server_url)) }
            return
        }
        session.serverUrl = url
        updateLogin { it.copy(serverUrl = url, signingIn = true, error = null) }
        viewModelScope.launch {
            try {
                val response = api.login(url, truckId, login.pin)
                session.saveSession(response)
                TrackingRepository.clearAuthExpired()
                mutableState.update {
                    it.copy(
                        signedIn = true,
                        login = it.login.copy(pin = "", signingIn = false, error = null, notice = null),
                        route = RouteUiState(
                            truckName = response.truck.name,
                            loading = true,
                            voiceEnabled = it.route.voiceEnabled,
                        ),
                    )
                }
                loadRoute()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = if (e is ApiException && e.isUnauthorized) {
                    e.message?.takeIf { it.isNotBlank() } ?: string(R.string.error_wrong_pin)
                } else {
                    describe(e)
                }
                updateLogin { it.copy(signingIn = false, error = message) }
            }
        }
    }

    override fun signOut() = signOutInternal(notice = null)

    // endregion

    // region Route

    /** Downloads the truck's published route, falling back to the saved copy when offline. */
    override fun loadRoute() {
        val current = session.session()
        if (current == null) {
            signOutInternal(string(R.string.notice_signed_out))
            return
        }
        routeJob?.cancel()
        updateRoute { it.copy(truckName = current.truckName, loading = true, error = null) }
        routeJob = viewModelScope.launch {
            when (val result = fetchRoute(current)) {
                is RouteFetch.Fresh -> showRoute(result.response, notice = null, current)
                is RouteFetch.Saved -> showRoute(
                    result.response,
                    notice = string(R.string.offline_saved_route, formatSavedTime(result.savedAtMillis)),
                    current,
                )
                is RouteFetch.Failed ->
                    if (result.signedOut) {
                        signOutInternal(result.message)
                    } else {
                        updateRoute { it.copy(loading = false, error = result.message) }
                    }
            }
        }
    }

    private sealed interface RouteFetch {
        data class Fresh(val response: RouteResponse) : RouteFetch
        data class Saved(val response: RouteResponse, val savedAtMillis: Long) : RouteFetch
        data class Failed(val message: String, val signedOut: Boolean = false) : RouteFetch
    }

    private suspend fun fetchRoute(current: Session): RouteFetch {
        var failure: Exception? = null
        try {
            val raw = api.routeJson(session.serverUrl, current.token)
            val parsed = api.parseRoute(raw)
            withContext(Dispatchers.IO) { cache.saveRoute(current.truckId, raw) }
            return RouteFetch.Fresh(parsed)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            if (e.isUnauthorized) return RouteFetch.Failed(string(R.string.notice_signed_out), signedOut = true)
            // The plan has no route for this truck: a saved older route would be wrong.
            if (e.status == 404) {
                return RouteFetch.Failed(e.message?.takeIf { it.isNotBlank() } ?: string(R.string.error_no_route))
            }
            failure = e
        } catch (e: Exception) {
            failure = e
        }
        val saved = withContext(Dispatchers.IO) { cache.loadRoute(current.truckId) }
        if (saved != null) {
            val parsed = try {
                api.parseRoute(saved.text)
            } catch (e: IllegalArgumentException) {
                null
            }
            if (parsed != null) return RouteFetch.Saved(parsed, saved.savedAtMillis)
        }
        return RouteFetch.Failed(describe(failure))
    }

    private suspend fun showRoute(response: RouteResponse, notice: String?, current: Session) {
        val loaded = try {
            withContext(Dispatchers.Default) { RouteMapper.toLoadedRoute(response) }
        } catch (e: IllegalArgumentException) {
            updateRoute { it.copy(loading = false, error = string(R.string.error_bad_route)) }
            return
        }
        val newTracker = RouteProgressTracker(loaded.route)
        tracker = newTracker
        scheduler = VoicePromptScheduler(loaded.route, loaded.units)
        estimator = RouteTimeEstimator(loaded.route)
        bladeOverride = null
        val progress = newTracker.progress
        val planned = loaded.route.instructions[progress.currentInstructionIndex].plow
        TrackingRepository.setBladeDown(planned)
        updateRoute {
            it.copy(
                loading = false,
                error = null,
                loaded = loaded,
                savedRouteNotice = notice,
                nav = navigationUi(loaded, progress),
                bladeDown = planned,
                bladeOverridden = false,
                voiceAvailable = voice.available,
            )
        }
        TrackingRepository.status.value.lastPosition?.let(::onPosition)
        loadStreets(current)
    }

    private suspend fun loadStreets(current: Session) {
        val streets = try {
            val json = api.streetsJson(session.serverUrl, current.token)
            withContext(Dispatchers.IO) { cache.saveStreets(json) }
            json
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            withContext(Dispatchers.IO) { cache.loadStreets() }?.text
        }
        if (streets != null) updateRoute { it.copy(streetsGeoJson = streets) }
    }

    // endregion

    // region Navigation

    private fun onPosition(position: TruckPosition) {
        val loaded = mutableState.value.route.loaded ?: return
        val activeTracker = tracker ?: return
        val fix = GpsFix(
            lat = position.lat,
            lon = position.lon,
            timeMillis = position.timeMillis,
            headingDeg = position.bearingDeg?.toDouble(),
            speedMps = position.speedMps?.toDouble(),
            accuracyM = position.accuracyM?.toDouble(),
        )
        applyProgress(loaded, activeTracker.update(fix))
    }

    override fun nextInstruction() = jumpBy(1)

    override fun previousInstruction() = jumpBy(-1)

    private fun jumpBy(delta: Int) {
        val loaded = mutableState.value.route.loaded ?: return
        val activeTracker = tracker ?: return
        applyProgress(loaded, activeTracker.jumpToInstruction(activeTracker.progress.currentInstructionIndex + delta))
    }

    private fun applyProgress(loaded: LoadedRoute, progress: RouteProgress) {
        val previousIndex = mutableState.value.route.nav?.instructionIndex
        if (previousIndex != null && previousIndex != progress.currentInstructionIndex) bladeOverride = null
        val planned = loaded.route.instructions[progress.currentInstructionIndex].plow
        val blade = bladeOverride ?: planned
        TrackingRepository.setBladeDown(blade)
        scheduler?.onProgress(progress)?.let { prompt -> voice.speak(prompt.text) }
        updateRoute {
            it.copy(
                nav = navigationUi(loaded, progress),
                bladeDown = blade,
                bladeOverridden = bladeOverride != null,
                voiceAvailable = voice.available,
            )
        }
    }

    private fun navigationUi(loaded: LoadedRoute, progress: RouteProgress): NavigationUi {
        val route = loaded.route
        val instructions = route.instructions
        val current = instructions[progress.currentInstructionIndex]
        val nextIndex = progress.nextInstructionIndex
        val target = if (nextIndex != null) instructions[nextIndex] else current
        val following = nextIndex?.let { instructions.getOrNull(it + 1) }
        val remainingMinutes = estimator?.remainingMinutes(progress.distanceAlongM) ?: 0.0
        return NavigationUi(
            instructionIndex = progress.currentInstructionIndex,
            instructionCount = instructions.size,
            maneuverIcon = target.icon,
            distanceLabel = if (progress.arrived) "" else DistanceFormatter.format(progress.distanceToNextManeuverM, loaded.units),
            instructionText = target.text,
            thenIcon = following?.icon,
            thenText = following?.text,
            currentStreet = current.streetName,
            distanceAlongM = progress.distanceAlongM,
            percentComplete = (progress.fractionComplete * 100).roundToInt().coerceIn(0, 100),
            remainingTimeLabel = DurationFormatter.format(remainingMinutes),
            remainingDistanceLabel = DistanceFormatter.format(progress.remainingDistanceM, loaded.units),
            maneuverPoint = nextIndex?.let { route.path.pointAt(route.maneuverDistanceM(it)) },
            offRoute = progress.offRoute,
            arrived = progress.arrived,
            canGoBack = progress.currentInstructionIndex > 0,
            canGoForward = nextIndex != null,
        )
    }

    /** Flips the blade. The override lasts until the next instruction, which sets it again. */
    override fun toggleBlade() {
        val route = mutableState.value.route
        val down = !route.bladeDown
        val planned = route.loaded?.let { loaded ->
            route.nav?.let { nav -> loaded.route.instructions[nav.instructionIndex].plow }
        }
        bladeOverride = if (planned != null && planned == down) null else down
        TrackingRepository.setBladeDown(down)
        updateRoute { it.copy(bladeDown = down, bladeOverridden = bladeOverride != null) }
    }

    override fun toggleVoice() {
        val enabled = !mutableState.value.route.voiceEnabled
        voice.enabled = enabled
        session.voiceEnabled = enabled
        updateRoute { it.copy(voiceEnabled = enabled, voiceAvailable = voice.available) }
    }

    /** The driver moved the map by hand: stop following the truck. */
    override fun onMapGesture() {
        if (mutableState.value.route.followCamera) updateRoute { it.copy(followCamera = false) }
    }

    override fun recenter() = updateRoute { it.copy(followCamera = true) }

    override fun downloadOfflineMap() {
        val loaded = mutableState.value.route.loaded ?: return
        val styleUrl = loaded.styleUrl ?: return
        offlineMaps.download(
            styleUrl = styleUrl,
            bounds = loaded.bounds.padded(OFFLINE_MAP_PADDING_M),
            key = "${loaded.planId}-${loaded.routeId}-${styleUrl.hashCode()}",
        )
    }

    // endregion

    // region Tracking

    /** Starts GPS recording; call once location permission is granted. */
    override fun startTracking() {
        updateRoute { it.copy(locationPermissionDenied = false) }
        if (session.session() == null) return
        try {
            TrackingService.start(app)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Could not start GPS recording", e)
        } catch (e: SecurityException) {
            Log.w(TAG, "Could not start GPS recording", e)
        }
    }

    override fun onLocationPermissionDenied() = updateRoute { it.copy(locationPermissionDenied = true) }

    private fun onTrackingStatus(status: TrackingStatus) {
        if (status.authExpired && mutableState.value.signedIn) {
            signOutInternal(string(R.string.notice_signed_out))
            return
        }
        updateRoute { it.copy(tracking = status) }
    }

    // endregion

    private fun signOutInternal(notice: String?) {
        routeJob?.cancel()
        TrackingService.stop(app)
        TrackingRepository.clearAuthExpired()
        TrackingRepository.setBladeDown(false)
        offlineMaps.pause()
        voice.stop()
        session.clearSession()
        tracker = null
        scheduler = null
        estimator = null
        bladeOverride = null
        mutableState.update {
            it.copy(
                signedIn = false,
                login = it.login.copy(pin = "", signingIn = false, error = null, notice = notice),
                route = RouteUiState(voiceEnabled = it.route.voiceEnabled),
            )
        }
        loadTrucks()
    }

    override fun onCleared() {
        offlineMaps.pause()
        voice.shutdown()
        super.onCleared()
    }

    private fun initialState(): DriverUiState {
        val current = session.session()
        return DriverUiState(
            signedIn = current != null,
            login = LoginUiState(serverUrl = session.serverUrl, selectedTruckId = session.lastTruckId),
            route = RouteUiState(
                truckName = current?.truckName.orEmpty(),
                loading = current != null,
                voiceEnabled = session.voiceEnabled,
            ),
            versionLabel = versionLabel(),
        )
    }

    private fun versionLabel(): String {
        val sha = BuildConfig.GIT_SHA
        return if (sha.isBlank() || sha == "dev") {
            string(R.string.version_label, BuildConfig.VERSION_NAME, BuildConfig.BUILD_NUMBER)
        } else {
            string(R.string.version_label_with_sha, BuildConfig.VERSION_NAME, BuildConfig.BUILD_NUMBER, sha.take(7))
        }
    }

    private fun describe(error: Throwable?): String = when (error) {
        is ApiException -> when (error.status) {
            429 -> string(R.string.error_rate_limited)
            in 500..599 -> string(R.string.error_server, error.status)
            else -> error.message?.takeIf { it.isNotBlank() } ?: string(R.string.error_server, error.status)
        }
        is InvalidServerUrlException -> string(R.string.error_server_url)
        is SerializationException -> string(R.string.error_unexpected_response)
        is IOException -> string(R.string.error_unreachable)
        else -> string(R.string.error_unexpected_response)
    }

    private fun formatSavedTime(millis: Long): String {
        val flags = if (DateUtils.isToday(millis)) {
            DateUtils.FORMAT_SHOW_TIME
        } else {
            DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
        }
        return DateUtils.formatDateTime(app, millis, flags)
    }

    private fun string(@StringRes id: Int, vararg args: Any): String = app.getString(id, *args)

    private inline fun updateLogin(crossinline transform: (LoginUiState) -> LoginUiState) =
        mutableState.update { it.copy(login = transform(it.login)) }

    private inline fun updateRoute(crossinline transform: (RouteUiState) -> RouteUiState) =
        mutableState.update { it.copy(route = transform(it.route)) }

    private companion object {
        const val TAG = "PlowmapDriver"
        const val MAX_PIN_LENGTH = 12
        const val OFFLINE_MAP_PADDING_M = 500.0
    }
}
