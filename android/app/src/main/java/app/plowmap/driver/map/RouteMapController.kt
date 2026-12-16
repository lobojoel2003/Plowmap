package app.plowmap.driver.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.Log
import app.plowmap.core.GeoBounds
import app.plowmap.core.LatLon
import app.plowmap.core.NavRoute
import app.plowmap.core.RouteGeometry
import app.plowmap.driver.tracking.TruckPosition
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.abs

/**
 * Draws the route, the town's streets, the next maneuver and the truck on a [MapLibreMap], and
 * moves the camera. Data set before the style has loaded is applied once it has.
 * Must be used on the main thread.
 */
class RouteMapController(
    private val context: Context,
    private val map: MapLibreMap,
) {
    private var style: Style? = null
    private var styleKey: String? = null
    private var requestedStyleUrl: String? = null

    private var route: NavRoute? = null
    private var routeColor: String = MapStyles.TRUCK_COLOR
    private var streetsGeoJson: String? = null
    private var distanceAlongM = 0.0
    private var drawnDistanceM = Double.NaN
    private var maneuver: LatLon? = null
    private var truck: TruckPosition? = null
    private var lastBearing = 0.0
    private var fittedBounds: GeoBounds? = null
    private var pendingFit: GeoBounds? = null

    init {
        map.uiSettings.setCompassEnabled(true)
        map.uiSettings.setLogoEnabled(false)
        map.uiSettings.setAttributionEnabled(true)
        map.setMinZoomPreference(MIN_ZOOM)
        map.setMaxZoomPreference(MAX_ZOOM)
    }

    /** Loads the town basemap, or the built-in offline style when [styleUrl] is null. */
    fun setStyle(styleUrl: String?) {
        requestedStyleUrl = styleUrl
        loadStyle(styleUrl ?: OFFLINE_KEY)
    }

    /** The basemap failed to load (no network, bad URL): fall back to the offline style. */
    fun onStyleFailed() {
        if (styleKey != OFFLINE_KEY) {
            Log.w(TAG, "Basemap failed to load, using the offline style")
            loadStyle(OFFLINE_KEY)
        }
    }

    fun setStreets(geoJson: String?) {
        if (geoJson == streetsGeoJson) return
        streetsGeoJson = geoJson
        style?.let(::applyStreets)
    }

    fun setRoute(newRoute: NavRoute, color: String, bounds: GeoBounds) {
        if (newRoute === route && color == routeColor) return
        route = newRoute
        routeColor = color
        drawnDistanceM = Double.NaN
        style?.let { s ->
            applyRouteColor(s)
            applyProgress(s)
        }
        if (fittedBounds != bounds) {
            fittedBounds = bounds
            pendingFit = bounds
            if (style != null) fitPending()
        }
    }

    fun setProgress(distanceAlongM: Double) {
        this.distanceAlongM = distanceAlongM
        style?.let(::applyProgress)
    }

    fun setManeuver(point: LatLon?) {
        if (point == maneuver) return
        maneuver = point
        style?.let(::applyManeuver)
    }

    fun setTruck(position: TruckPosition?) {
        truck = position
        val bearing = position?.bearingDeg
        val speed = position?.speedMps
        if (bearing != null && (speed == null || speed >= HEADING_MIN_SPEED_MPS)) lastBearing = bearing.toDouble()
        style?.let(::applyTruck)
    }

    /** Centres the camera on the truck, heading up, with the truck in the lower part of the map. */
    fun follow(animate: Boolean) {
        val position = truck ?: return
        val camera = CameraPosition.Builder()
            .target(LatLng(position.lat, position.lon))
            .zoom(FOLLOW_ZOOM)
            .tilt(FOLLOW_TILT)
            .bearing(lastBearing)
            .padding(0.0, map.height * FOLLOW_TOP_PADDING_FRACTION, 0.0, 0.0)
            .build()
        val update = CameraUpdateFactory.newCameraPosition(camera)
        if (animate) map.animateCamera(update, FOLLOW_ANIMATION_MS) else map.moveCamera(update)
    }

    /** Shows the whole route. */
    fun showWholeRoute() {
        pendingFit = fittedBounds
        fitPending()
    }

    private fun loadStyle(key: String) {
        if (key == styleKey) return
        styleKey = key
        style = null
        drawnDistanceM = Double.NaN
        val builder = if (key == OFFLINE_KEY) {
            Style.Builder().fromJson(MapStyles.OFFLINE_STYLE_JSON)
        } else {
            Style.Builder().fromUri(key)
        }
        map.setStyle(builder) { loaded ->
            if (styleKey != key) return@setStyle
            style = loaded
            installLayers(loaded)
            fitPending()
        }
    }

    private fun installLayers(s: Style) {
        val empty = FeatureCollection.fromFeatures(emptyList<Feature>())
        val lineWidth = { low: Float, high: Float ->
            Expression.interpolate(
                Expression.exponential(1.5),
                Expression.zoom(),
                Expression.stop(12, low),
                Expression.stop(18, high),
            )
        }

        s.addSource(GeoJsonSource(SRC_STREETS, empty))
        s.addLayer(
            LineLayer(LAYER_STREETS, SRC_STREETS).withProperties(
                PropertyFactory.lineColor(MapStyles.STREET_COLOR),
                PropertyFactory.lineWidth(lineWidth(0.8f, 6f)),
                PropertyFactory.lineOpacity(0.85f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )

        s.addSource(GeoJsonSource(SRC_DRIVEN, empty))
        s.addLayer(
            LineLayer(LAYER_DRIVEN, SRC_DRIVEN).withProperties(
                PropertyFactory.lineColor(MapStyles.DRIVEN_COLOR),
                PropertyFactory.lineWidth(lineWidth(3f, 14f)),
                PropertyFactory.lineOpacity(0.9f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )

        s.addSource(GeoJsonSource(SRC_ROUTE, empty))
        s.addLayer(
            LineLayer(LAYER_DEADHEAD, SRC_ROUTE)
                .withFilter(Expression.eq(Expression.get(PROP_PLOW), false))
                .withProperties(
                    PropertyFactory.lineColor(MapStyles.DEADHEAD_COLOR),
                    PropertyFactory.lineWidth(lineWidth(1.5f, 7f)),
                    PropertyFactory.lineDasharray(arrayOf(2f, 1.5f)),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                ),
        )
        s.addLayer(
            LineLayer(LAYER_PLOW_CASING, SRC_ROUTE)
                .withFilter(Expression.eq(Expression.get(PROP_PLOW), true))
                .withProperties(
                    PropertyFactory.lineColor(MapStyles.CASING_COLOR),
                    PropertyFactory.lineWidth(lineWidth(5f, 20f)),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                ),
        )
        s.addLayer(
            LineLayer(LAYER_PLOW, SRC_ROUTE)
                .withFilter(Expression.eq(Expression.get(PROP_PLOW), true))
                .withProperties(
                    PropertyFactory.lineColor(routeColor),
                    PropertyFactory.lineWidth(lineWidth(3f, 14f)),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                ),
        )

        s.addSource(GeoJsonSource(SRC_MANEUVER, empty))
        s.addLayer(
            CircleLayer(LAYER_MANEUVER, SRC_MANEUVER).withProperties(
                PropertyFactory.circleRadius(9f),
                PropertyFactory.circleColor(MapStyles.MANEUVER_FILL_COLOR),
                PropertyFactory.circleStrokeWidth(4f),
                PropertyFactory.circleStrokeColor(routeColor),
                PropertyFactory.circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_MAP),
            ),
        )

        s.addImage(IMAGE_TRUCK, truckArrow())
        s.addSource(GeoJsonSource(SRC_TRUCK, empty))
        s.addLayer(
            CircleLayer(LAYER_TRUCK_HALO, SRC_TRUCK).withProperties(
                PropertyFactory.circleRadius(24f),
                PropertyFactory.circleColor(MapStyles.TRUCK_COLOR),
                PropertyFactory.circleOpacity(0.18f),
                PropertyFactory.circlePitchAlignment(Property.CIRCLE_PITCH_ALIGNMENT_MAP),
            ),
        )
        s.addLayer(
            SymbolLayer(LAYER_TRUCK, SRC_TRUCK).withProperties(
                PropertyFactory.iconImage(IMAGE_TRUCK),
                PropertyFactory.iconRotate(Expression.get(PROP_BEARING)),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                PropertyFactory.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            ),
        )

        applyStreets(s)
        applyProgress(s)
        applyManeuver(s)
        applyTruck(s)
    }

    private fun applyStreets(s: Style) {
        val source = s.getSourceAs<GeoJsonSource>(SRC_STREETS) ?: return
        val json = streetsGeoJson
        if (json.isNullOrBlank()) {
            source.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
            return
        }
        try {
            source.setGeoJson(json)
        } catch (e: RuntimeException) {
            Log.w(TAG, "Streets GeoJSON could not be drawn", e)
        }
    }

    private fun applyRouteColor(s: Style) {
        s.getLayerAs<LineLayer>(LAYER_PLOW)?.setProperties(PropertyFactory.lineColor(routeColor))
        s.getLayerAs<CircleLayer>(LAYER_MANEUVER)?.setProperties(PropertyFactory.circleStrokeColor(routeColor))
    }

    private fun applyProgress(s: Style) {
        val r = route ?: return
        if (!drawnDistanceM.isNaN() && abs(drawnDistanceM - distanceAlongM) < REDRAW_STEP_M) return
        drawnDistanceM = distanceAlongM

        val remaining = RouteGeometry.remaining(r, distanceAlongM).map { stretch ->
            val feature = Feature.fromGeometry(lineString(stretch.points))
            feature.addBooleanProperty(PROP_PLOW, stretch.plow)
            feature
        }
        s.getSourceAs<GeoJsonSource>(SRC_ROUTE)?.setGeoJson(FeatureCollection.fromFeatures(remaining))

        val drivenPoints = RouteGeometry.driven(r, distanceAlongM)
        val driven = if (drivenPoints.size >= 2) listOf(Feature.fromGeometry(lineString(drivenPoints))) else emptyList()
        s.getSourceAs<GeoJsonSource>(SRC_DRIVEN)?.setGeoJson(FeatureCollection.fromFeatures(driven))
    }

    private fun applyManeuver(s: Style) {
        val point = maneuver
        val features = if (point == null) emptyList() else listOf(Feature.fromGeometry(Point.fromLngLat(point.lon, point.lat)))
        s.getSourceAs<GeoJsonSource>(SRC_MANEUVER)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun applyTruck(s: Style) {
        val position = truck
        val features = if (position == null) {
            emptyList()
        } else {
            val feature = Feature.fromGeometry(Point.fromLngLat(position.lon, position.lat))
            feature.addNumberProperty(PROP_BEARING, lastBearing)
            listOf(feature)
        }
        s.getSourceAs<GeoJsonSource>(SRC_TRUCK)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun fitPending() {
        val bounds = pendingFit ?: return
        if (style == null || map.width <= 0f || map.height <= 0f) return
        pendingFit = null
        try {
            val padding = (FIT_PADDING_DP * context.resources.displayMetrics.density).toInt()
            // Drop the follow-mode padding, which would push the route off centre.
            map.moveCamera(CameraUpdateFactory.paddingTo(0.0, 0.0, 0.0, 0.0))
            map.moveCamera(
                CameraUpdateFactory.newLatLngBounds(
                    LatLngBounds.from(bounds.north, bounds.east, bounds.south, bounds.west),
                    padding,
                ),
            )
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not fit the route on screen", e)
        }
    }

    private fun lineString(points: List<LatLon>): LineString =
        LineString.fromLngLats(points.map { Point.fromLngLat(it.lon, it.lat) })

    /** A navigation arrow pointing up, rotated on the map by the truck's bearing. */
    private fun truckArrow(): Bitmap {
        val density = context.resources.displayMetrics.density
        val size = (TRUCK_ICON_DP * density).toInt().coerceAtLeast(16)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val s = size.toFloat()
        val arrow = Path().apply {
            moveTo(s * 0.5f, s * 0.08f)
            lineTo(s * 0.86f, s * 0.9f)
            lineTo(s * 0.5f, s * 0.7f)
            lineTo(s * 0.14f, s * 0.9f)
            close()
        }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(MapStyles.TRUCK_COLOR)
            style = Paint.Style.FILL
        }
        val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * density
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(arrow, fill)
        canvas.drawPath(arrow, outline)
        return bitmap
    }

    private companion object {
        const val TAG = "PlowmapMap"
        const val OFFLINE_KEY = "plowmap:offline"

        const val SRC_STREETS = "plowmap-streets"
        const val SRC_DRIVEN = "plowmap-driven"
        const val SRC_ROUTE = "plowmap-route"
        const val SRC_MANEUVER = "plowmap-maneuver"
        const val SRC_TRUCK = "plowmap-truck"

        const val LAYER_STREETS = "plowmap-streets-line"
        const val LAYER_DRIVEN = "plowmap-driven-line"
        const val LAYER_DEADHEAD = "plowmap-route-deadhead"
        const val LAYER_PLOW_CASING = "plowmap-route-plow-casing"
        const val LAYER_PLOW = "plowmap-route-plow"
        const val LAYER_MANEUVER = "plowmap-maneuver-point"
        const val LAYER_TRUCK_HALO = "plowmap-truck-halo"
        const val LAYER_TRUCK = "plowmap-truck-arrow"

        const val IMAGE_TRUCK = "plowmap-truck-arrow"
        const val PROP_PLOW = "plow"
        const val PROP_BEARING = "bearing"

        const val MIN_ZOOM = 9.0
        const val MAX_ZOOM = 19.5
        const val FOLLOW_ZOOM = 16.5
        const val FOLLOW_TILT = 45.0
        const val FOLLOW_TOP_PADDING_FRACTION = 0.45
        const val FOLLOW_ANIMATION_MS = 900
        const val FIT_PADDING_DP = 48
        const val TRUCK_ICON_DP = 36
        const val HEADING_MIN_SPEED_MPS = 2f
        const val REDRAW_STEP_M = 4.0
    }
}
