package app.plowmap.driver.tracking

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** One location fix from the device. */
data class TruckPosition(
    val lat: Double,
    val lon: Double,
    val timeMillis: Long,
    val speedMps: Float?,
    val bearingDeg: Float?,
    val accuracyM: Float?,
)

/** What the tracking service is doing, for the screen. */
data class TrackingStatus(
    val running: Boolean = false,
    val lastPosition: TruckPosition? = null,
    /** Whether any location provider is switched on. */
    val locationEnabled: Boolean = true,
    /** Points waiting on disk for upload. */
    val queued: Int = 0,
    val lastUploadMillis: Long? = null,
    /** True while uploads fail because the server is unreachable. */
    val uploadFailing: Boolean = false,
    /** The server rejected the token; the driver must sign in again. */
    val authExpired: Boolean = false,
)

/** Shares state between [TrackingService] and the UI. */
object TrackingRepository {
    private val mutableStatus = MutableStateFlow(TrackingStatus())
    val status: StateFlow<TrackingStatus> = mutableStatus.asStateFlow()

    private val mutablePositions = MutableSharedFlow<TruckPosition>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Every fix, in order, for route matching. */
    val positions: SharedFlow<TruckPosition> = mutablePositions.asSharedFlow()

    private val mutableBladeDown = MutableStateFlow(false)

    /** Blade state stamped on each recorded point. */
    val bladeDown: StateFlow<Boolean> = mutableBladeDown.asStateFlow()

    fun setBladeDown(down: Boolean) {
        mutableBladeDown.value = down
    }

    fun clearAuthExpired() = mutableStatus.update { it.copy(authExpired = false) }

    internal fun publishPosition(position: TruckPosition) {
        mutableStatus.update { it.copy(lastPosition = position) }
        mutablePositions.tryEmit(position)
    }

    internal fun updateStatus(transform: (TrackingStatus) -> TrackingStatus) = mutableStatus.update(transform)
}
