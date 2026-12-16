package app.plowmap.driver.data

import android.content.Context
import androidx.core.content.edit
import java.time.Instant
import java.time.format.DateTimeParseException

/** The signed-in truck. */
data class Session(
    val token: String,
    val truckId: Long,
    val truckName: String,
    /** Token expiry in epoch milliseconds, if the server sent one. */
    val expiresAtMillis: Long?,
)

/** Settings and the driver session, kept in app-private shared preferences. */
class SessionStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var serverUrl: String
        get() = prefs.getString(KEY_SERVER_URL, null) ?: DEFAULT_SERVER_URL
        set(value) = prefs.edit { putString(KEY_SERVER_URL, value) }

    var lastTruckId: Long?
        get() = prefs.getLong(KEY_LAST_TRUCK_ID, -1L).takeIf { it >= 0 }
        set(value) = prefs.edit {
            if (value == null) remove(KEY_LAST_TRUCK_ID) else putLong(KEY_LAST_TRUCK_ID, value)
        }

    var voiceEnabled: Boolean
        get() = prefs.getBoolean(KEY_VOICE, true)
        set(value) = prefs.edit { putBoolean(KEY_VOICE, value) }

    /** The current session, or null when signed out or the token has expired. */
    fun session(nowMillis: Long = System.currentTimeMillis()): Session? {
        val token = prefs.getString(KEY_TOKEN, null) ?: return null
        val truckId = prefs.getLong(KEY_TRUCK_ID, -1L).takeIf { it >= 0 } ?: return null
        val expires = prefs.getLong(KEY_EXPIRES_AT, -1L).takeIf { it > 0 }
        if (expires != null && expires <= nowMillis) return null
        return Session(
            token = token,
            truckId = truckId,
            truckName = prefs.getString(KEY_TRUCK_NAME, null).orEmpty(),
            expiresAtMillis = expires,
        )
    }

    fun saveSession(login: LoginResponse) {
        val expires = parseInstantMillis(login.expiresAt)
        prefs.edit {
            putString(KEY_TOKEN, login.token)
            putLong(KEY_TRUCK_ID, login.truck.id)
            putString(KEY_TRUCK_NAME, login.truck.name)
            putLong(KEY_EXPIRES_AT, expires ?: -1L)
            putLong(KEY_LAST_TRUCK_ID, login.truck.id)
        }
    }

    fun clearSession() {
        prefs.edit {
            remove(KEY_TOKEN)
            remove(KEY_TRUCK_ID)
            remove(KEY_TRUCK_NAME)
            remove(KEY_EXPIRES_AT)
        }
    }

    companion object {
        /** The host machine as seen from the Android emulator. */
        const val DEFAULT_SERVER_URL = "http://10.0.2.2:3000"

        private const val PREFS_NAME = "plowmap_session"
        private const val KEY_SERVER_URL = "server_url"
        private const val KEY_TOKEN = "token"
        private const val KEY_TRUCK_ID = "truck_id"
        private const val KEY_TRUCK_NAME = "truck_name"
        private const val KEY_EXPIRES_AT = "expires_at"
        private const val KEY_LAST_TRUCK_ID = "last_truck_id"
        private const val KEY_VOICE = "voice_enabled"

        fun parseInstantMillis(value: String?): Long? {
            if (value.isNullOrBlank()) return null
            return try {
                Instant.parse(value).toEpochMilli()
            } catch (e: DateTimeParseException) {
                null
            }
        }
    }
}
