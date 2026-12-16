package app.plowmap.driver

import android.app.Application
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import org.maplibre.android.MapLibre

class PlowmapApp : Application() {

    override fun onCreate() {
        super.onCreate()
        MapLibre.getInstance(this)
        createNotificationChannels()
    }

    private fun createNotificationChannels() {
        val tracking = NotificationChannelCompat.Builder(CHANNEL_TRACKING, NotificationManagerCompat.IMPORTANCE_LOW)
            .setName(getString(R.string.tracking_channel_name))
            .setDescription(getString(R.string.tracking_channel_description))
            .setShowBadge(false)
            .build()
        NotificationManagerCompat.from(this).createNotificationChannel(tracking)
    }

    companion object {
        const val CHANNEL_TRACKING = "tracking"
    }
}
