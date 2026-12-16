package app.plowmap.driver.map

import android.content.Context
import android.util.Log
import app.plowmap.core.GeoBounds
import app.plowmap.driver.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition

/** Progress of saving basemap tiles for offline use. */
sealed interface OfflineMapState {
    data object Idle : OfflineMapState

    data class Downloading(val percent: Int) : OfflineMapState

    data object Ready : OfflineMapState

    data class Failed(val message: String) : OfflineMapState
}

/**
 * Saves the town basemap around the route (zoom 11 to 17) with MapLibre's offline database so
 * the map keeps working without coverage. Only one region is kept; older Plowmap regions are
 * deleted. All methods must be called on the main thread.
 */
class OfflineMapDownloader(context: Context) {

    private val appContext = context.applicationContext
    private val mutableState = MutableStateFlow<OfflineMapState>(OfflineMapState.Idle)
    val state: StateFlow<OfflineMapState> = mutableState.asStateFlow()

    private var activeRegion: OfflineRegion? = null

    /** Starts or resumes the download of [bounds] in [styleUrl]; [key] identifies the area. */
    fun download(styleUrl: String, bounds: GeoBounds, key: String) {
        if (mutableState.value is OfflineMapState.Downloading) return
        mutableState.value = OfflineMapState.Downloading(0)
        val manager = OfflineManager.getInstance(appContext)
        manager.setOfflineMapboxTileCountLimit(TILE_LIMIT)
        val metadata = (METADATA_PREFIX + key).toByteArray(Charsets.UTF_8)
        manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(offlineRegions: Array<OfflineRegion>?) {
                val regions = offlineRegions?.toList().orEmpty()
                val existing = regions.firstOrNull { it.metadata.contentEquals(metadata) }
                regions
                    .filter { it !== existing && isPlowmapRegion(it) }
                    .forEach { it.delete(LoggingDeleteCallback) }
                if (existing != null) {
                    observe(existing)
                } else {
                    create(manager, styleUrl, bounds, metadata)
                }
            }

            override fun onError(error: String) {
                Log.w(TAG, "Could not list offline regions: $error")
                create(manager, styleUrl, bounds, metadata)
            }
        })
    }

    /** Pauses an active download (it resumes on the next [download] of the same area). */
    fun pause() {
        activeRegion?.setDownloadState(OfflineRegion.STATE_INACTIVE)
        activeRegion = null
        if (mutableState.value is OfflineMapState.Downloading) mutableState.value = OfflineMapState.Idle
    }

    private fun create(manager: OfflineManager, styleUrl: String, bounds: GeoBounds, metadata: ByteArray) {
        val definition = OfflineTilePyramidRegionDefinition(
            styleUrl,
            LatLngBounds.from(bounds.north, bounds.east, bounds.south, bounds.west),
            MIN_ZOOM,
            MAX_ZOOM,
            appContext.resources.displayMetrics.density,
        )
        manager.createOfflineRegion(definition, metadata, object : OfflineManager.CreateOfflineRegionCallback {
            override fun onCreate(offlineRegion: OfflineRegion) = observe(offlineRegion)

            override fun onError(error: String) {
                fail(appContext.getString(R.string.offline_map_failed, error))
            }
        })
    }

    private fun observe(region: OfflineRegion) {
        activeRegion = region
        region.setObserver(object : OfflineRegion.OfflineRegionObserver {
            override fun onStatusChanged(status: OfflineRegionStatus) {
                if (activeRegion !== region) return
                if (status.isComplete) {
                    region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                    activeRegion = null
                    mutableState.value = OfflineMapState.Ready
                } else {
                    val required = status.requiredResourceCount
                    val percent = if (required > 0) (status.completedResourceCount * 100 / required).toInt() else 0
                    mutableState.value = OfflineMapState.Downloading(percent.coerceIn(0, 99))
                }
            }

            override fun onError(error: OfflineRegionError) {
                // Connection errors are retried by MapLibre on its own; others end the attempt.
                if (error.reason == OfflineRegionError.REASON_CONNECTION) return
                region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                fail(appContext.getString(R.string.offline_map_failed, error.message))
            }

            override fun mapboxTileCountLimitExceeded(limit: Long) {
                region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                fail(appContext.getString(R.string.offline_map_too_large))
            }
        })
        region.setDownloadState(OfflineRegion.STATE_ACTIVE)
    }

    private fun fail(message: String) {
        activeRegion = null
        mutableState.value = OfflineMapState.Failed(message)
    }

    private fun isPlowmapRegion(region: OfflineRegion): Boolean =
        String(region.metadata, Charsets.UTF_8).startsWith(METADATA_PREFIX)

    private object LoggingDeleteCallback : OfflineRegion.OfflineRegionDeleteCallback {
        override fun onDelete() = Unit

        override fun onError(error: String) {
            Log.w(TAG, "Could not delete an old offline region: $error")
        }
    }

    private companion object {
        const val TAG = "PlowmapOffline"
        const val METADATA_PREFIX = "plowmap:"
        const val MIN_ZOOM = 11.0
        const val MAX_ZOOM = 17.0
        const val TILE_LIMIT = 20_000L
    }
}
