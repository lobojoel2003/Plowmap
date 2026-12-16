package app.plowmap.driver.ui

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.plowmap.core.GeoBounds
import app.plowmap.core.LatLon
import app.plowmap.core.NavRoute
import app.plowmap.driver.map.RouteMapController
import app.plowmap.driver.tracking.TruckPosition
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView

/**
 * The MapLibre map inside Compose. The [MapView] follows the screen's lifecycle and is destroyed
 * when this leaves the composition.
 */
@Composable
fun RouteMap(
    route: NavRoute,
    routeColor: String,
    routeBounds: GeoBounds,
    styleUrl: String?,
    streetsGeoJson: String?,
    distanceAlongM: Double,
    maneuverPoint: LatLon?,
    truck: TruckPosition?,
    followCamera: Boolean,
    overviewRequest: Int,
    onUserGesture: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember { MapView(context).apply { onCreate(null) } }
    var controller by remember { mutableStateOf<RouteMapController?>(null) }
    val currentOnUserGesture by rememberUpdatedState(onUserGesture)

    DisposableEffect(lifecycle, mapView) {
        val bridge = MapViewLifecycle(mapView)
        val observer = LifecycleEventObserver { _, event -> bridge.onEvent(event) }
        lifecycle.addObserver(observer)
        val memoryCallbacks = object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit

            @Deprecated("Deprecated in Android")
            override fun onLowMemory() = mapView.onLowMemory()

            override fun onTrimMemory(level: Int) = Unit
        }
        context.registerComponentCallbacks(memoryCallbacks)
        onDispose {
            lifecycle.removeObserver(observer)
            context.unregisterComponentCallbacks(memoryCallbacks)
            controller = null
            bridge.destroy()
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { map ->
            val mapController = RouteMapController(context, map)
            mapView.addOnDidFailLoadingMapListener { mapController.onStyleFailed() }
            map.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) currentOnUserGesture()
            }
            controller = mapController
        }
    }

    controller?.let { c ->
        LaunchedEffect(c, styleUrl) { c.setStyle(styleUrl) }
        LaunchedEffect(c, streetsGeoJson) { c.setStreets(streetsGeoJson) }
        LaunchedEffect(c, route, routeColor, routeBounds) { c.setRoute(route, routeColor, routeBounds) }
        LaunchedEffect(c, distanceAlongM) { c.setProgress(distanceAlongM) }
        LaunchedEffect(c, maneuverPoint) { c.setManeuver(maneuverPoint) }
        LaunchedEffect(c, truck, followCamera) {
            c.setTruck(truck)
            if (followCamera) c.follow(animate = true)
        }
        LaunchedEffect(c, overviewRequest) {
            if (overviewRequest > 0) c.showWholeRoute()
        }
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

/** Forwards lifecycle events to a [MapView] exactly once each, in order. */
private class MapViewLifecycle(private val mapView: MapView) {
    private var started = false
    private var resumed = false
    private var destroyed = false

    fun onEvent(event: Lifecycle.Event) {
        when (event) {
            Lifecycle.Event.ON_START -> start()
            Lifecycle.Event.ON_RESUME -> resume()
            Lifecycle.Event.ON_PAUSE -> pause()
            Lifecycle.Event.ON_STOP -> stop()
            Lifecycle.Event.ON_DESTROY -> destroy()
            else -> Unit
        }
    }

    private fun start() {
        if (started || destroyed) return
        started = true
        mapView.onStart()
    }

    private fun resume() {
        start()
        if (resumed || destroyed) return
        resumed = true
        mapView.onResume()
    }

    private fun pause() {
        if (!resumed) return
        resumed = false
        mapView.onPause()
    }

    private fun stop() {
        pause()
        if (!started) return
        started = false
        mapView.onStop()
    }

    fun destroy() {
        if (destroyed) return
        stop()
        destroyed = true
        mapView.onDestroy()
    }
}
