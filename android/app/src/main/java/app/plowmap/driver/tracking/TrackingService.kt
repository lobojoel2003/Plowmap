package app.plowmap.driver.tracking

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationListenerCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.location.LocationRequestCompat
import app.plowmap.driver.MainActivity
import app.plowmap.driver.PlowmapApp
import app.plowmap.driver.R
import app.plowmap.driver.data.ApiException
import app.plowmap.driver.data.Network
import app.plowmap.driver.data.PositionPoint
import app.plowmap.driver.data.PositionQueue
import app.plowmap.driver.data.Session
import app.plowmap.driver.data.SessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.time.Instant

/**
 * Foreground service that records the truck's GPS track while the driver is signed in.
 *
 * Every fix is stamped with the blade state and appended to a per-truck queue on disk; an
 * uploader sends the queue to the server in order, backing off while offline, and deletes points
 * only after the server accepted them.
 */
class TrackingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pendingPoints = Channel<PositionPoint>(Channel.UNLIMITED)

    private lateinit var locationManager: LocationManager
    private lateinit var sessionStore: SessionStore

    @Volatile
    private var queue: PositionQueue? = null
    private var activeTruckId: Long? = null
    private var uploadJob: Job? = null
    private var listening = false
    private var lastGpsFixElapsed = 0L

    private val gpsListener = providerListener(LocationManager.GPS_PROVIDER)
    private val networkListener = providerListener(LocationManager.NETWORK_PROVIDER)

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        sessionStore = SessionStore(this)
        writerScope.launch {
            for (point in pendingPoints) {
                val target = queue ?: continue
                try {
                    target.append(point)
                    TrackingRepository.updateStatus { it.copy(queued = target.size()) }
                } catch (e: IOException) {
                    Log.w(TAG, "Could not queue a GPS point", e)
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val session = sessionStore.session()
        // startForeground must follow every startForegroundService call, even when we stop at once.
        if (!enterForeground(session?.truckName.orEmpty())) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (session == null || !hasLocationPermission(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        startTracking(session)
        return START_STICKY
    }

    override fun onDestroy() {
        stopLocationUpdates()
        uploadJob?.cancel()
        scope.cancel()
        // The writer drains points already received, then ends.
        pendingPoints.close()
        TrackingRepository.updateStatus { it.copy(running = false, uploadFailing = false) }
        super.onDestroy()
    }

    private fun enterForeground(truckName: String): Boolean = try {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(truckName),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
        )
        true
    } catch (e: RuntimeException) {
        // Android 12+ refuses foreground starts from the background; Android 14 also requires
        // the location permission to be granted at this moment.
        Log.w(TAG, "Could not start location tracking in the foreground", e)
        false
    }

    private fun startTracking(session: Session) {
        if (activeTruckId != session.truckId) {
            activeTruckId = session.truckId
            val truckQueue = PositionQueue(queueFile(this, session.truckId))
            queue = truckQueue
            scope.launch {
                TrackingRepository.updateStatus { it.copy(queued = truckQueue.size()) }
            }
        }
        TrackingRepository.updateStatus {
            it.copy(running = true, authExpired = false, locationEnabled = LocationManagerCompat.isLocationEnabled(locationManager))
        }
        startLocationUpdates()
        startUploader(sessionStore.serverUrl, session.token)
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        if (listening || !hasLocationPermission(this)) return
        val providers = locationManager.allProviders
        try {
            if (LocationManager.GPS_PROVIDER in providers) {
                LocationManagerCompat.requestLocationUpdates(
                    locationManager,
                    LocationManager.GPS_PROVIDER,
                    LocationRequestCompat.Builder(GPS_INTERVAL_MS)
                        .setMinUpdateDistanceMeters(GPS_MIN_DISTANCE_M)
                        .setQuality(LocationRequestCompat.QUALITY_HIGH_ACCURACY)
                        .build(),
                    gpsListener,
                    Looper.getMainLooper(),
                )
            }
            if (LocationManager.NETWORK_PROVIDER in providers) {
                LocationManagerCompat.requestLocationUpdates(
                    locationManager,
                    LocationManager.NETWORK_PROVIDER,
                    LocationRequestCompat.Builder(NETWORK_INTERVAL_MS)
                        .setMinUpdateDistanceMeters(GPS_MIN_DISTANCE_M)
                        .setQuality(LocationRequestCompat.QUALITY_BALANCED_POWER_ACCURACY)
                        .build(),
                    networkListener,
                    Looper.getMainLooper(),
                )
            }
            listening = true
        } catch (e: SecurityException) {
            Log.w(TAG, "Location permission was revoked", e)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Location provider unavailable", e)
        }
    }

    // Removing listeners needs no permission at runtime, but lint cannot know that the
    // permission may have been revoked meanwhile, so the calls are guarded anyway.
    @SuppressLint("MissingPermission")
    private fun stopLocationUpdates() {
        if (!listening) return
        try {
            LocationManagerCompat.removeUpdates(locationManager, gpsListener)
            LocationManagerCompat.removeUpdates(locationManager, networkListener)
        } catch (e: SecurityException) {
            Log.w(TAG, "Could not remove location listeners", e)
        }
        listening = false
    }

    private fun providerListener(source: String) = object : LocationListenerCompat {
        override fun onLocationChanged(location: Location) = onLocation(location, source)

        override fun onProviderEnabled(provider: String) = publishLocationEnabled()

        override fun onProviderDisabled(provider: String) = publishLocationEnabled()
    }

    private fun publishLocationEnabled() {
        TrackingRepository.updateStatus {
            it.copy(locationEnabled = LocationManagerCompat.isLocationEnabled(locationManager))
        }
    }

    private fun onLocation(location: Location, provider: String) {
        val now = SystemClock.elapsedRealtime()
        if (provider == LocationManager.GPS_PROVIDER) {
            lastGpsFixElapsed = now
        } else if (lastGpsFixElapsed > 0 && now - lastGpsFixElapsed < GPS_PREFERRED_WINDOW_MS) {
            // Network fixes only fill in while GPS is silent (tunnels, urban canyons, cold start).
            return
        }
        val position = TruckPosition(
            lat = location.latitude,
            lon = location.longitude,
            timeMillis = location.time,
            speedMps = if (location.hasSpeed()) location.speed else null,
            bearingDeg = if (location.hasBearing()) location.bearing else null,
            accuracyM = if (location.hasAccuracy()) location.accuracy else null,
        )
        TrackingRepository.publishPosition(position)
        pendingPoints.trySend(
            PositionPoint(
                lat = position.lat,
                lon = position.lon,
                ts = Instant.ofEpochMilli(position.timeMillis).toString(),
                speedMps = position.speedMps?.toDouble(),
                headingDeg = position.bearingDeg?.toDouble(),
                accuracyM = position.accuracyM?.toDouble(),
                plowDown = TrackingRepository.bladeDown.value,
            ),
        )
    }

    private fun startUploader(serverUrl: String, token: String) {
        uploadJob?.cancel()
        uploadJob = scope.launch {
            var backoffMs = UPLOAD_INTERVAL_MS
            while (isActive) {
                when (uploadPending(serverUrl, token)) {
                    UploadResult.DONE -> backoffMs = UPLOAD_INTERVAL_MS
                    UploadResult.FAILED -> backoffMs = (backoffMs * 2).coerceAtMost(MAX_BACKOFF_MS)
                    UploadResult.UNAUTHORIZED -> return@launch
                }
                delay(backoffMs)
            }
        }
    }

    private enum class UploadResult { DONE, FAILED, UNAUTHORIZED }

    /** Sends queued points in order, batch by batch, until the queue is empty or a send fails. */
    private suspend fun uploadPending(serverUrl: String, token: String): UploadResult {
        val target = queue ?: return UploadResult.DONE
        while (true) {
            val batch = try {
                target.peek(MAX_BATCH)
            } catch (e: IOException) {
                Log.w(TAG, "Could not read the GPS queue", e)
                return UploadResult.FAILED
            }
            if (batch.lineCount == 0) return UploadResult.DONE
            try {
                if (batch.points.isNotEmpty()) {
                    Network.api.postPositions(serverUrl, token, batch.points)
                }
                target.remove(batch.lineCount)
                TrackingRepository.updateStatus {
                    it.copy(
                        queued = target.size(),
                        lastUploadMillis = System.currentTimeMillis(),
                        uploadFailing = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                if (e.isUnauthorized) {
                    TrackingRepository.updateStatus { it.copy(authExpired = true, uploadFailing = true) }
                    return UploadResult.UNAUTHORIZED
                }
                Log.w(TAG, "Server refused GPS points: ${e.status}")
                TrackingRepository.updateStatus { it.copy(uploadFailing = true) }
                return UploadResult.FAILED
            } catch (e: IOException) {
                TrackingRepository.updateStatus { it.copy(uploadFailing = true) }
                return UploadResult.FAILED
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "Invalid server address", e)
                TrackingRepository.updateStatus { it.copy(uploadFailing = true) }
                return UploadResult.FAILED
            }
        }
    }

    private fun buildNotification(truckName: String): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val title = if (truckName.isBlank()) {
            getString(R.string.tracking_notification_title_generic)
        } else {
            getString(R.string.tracking_notification_title, truckName)
        }
        return NotificationCompat.Builder(this, PlowmapApp.CHANNEL_TRACKING)
            .setSmallIcon(R.drawable.ic_stat_plowmap)
            .setContentTitle(title)
            .setContentText(getString(R.string.tracking_notification_text))
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val TAG = "PlowmapTracking"
        private const val NOTIFICATION_ID = 42

        private const val GPS_INTERVAL_MS = 2_000L
        private const val NETWORK_INTERVAL_MS = 5_000L
        private const val GPS_MIN_DISTANCE_M = 5f
        private const val GPS_PREFERRED_WINDOW_MS = 10_000L

        private const val UPLOAD_INTERVAL_MS = 15_000L
        private const val MAX_BACKOFF_MS = 5 * 60_000L
        private const val MAX_BATCH = 500

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, TrackingService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, TrackingService::class.java))
        }

        fun hasLocationPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED

        /** Queued points are kept per truck so a later sign-in never sends them as another truck. */
        fun queueFile(context: Context, truckId: Long): File =
            File(File(context.filesDir, "positions"), "truck-$truckId.jsonl")
    }
}
