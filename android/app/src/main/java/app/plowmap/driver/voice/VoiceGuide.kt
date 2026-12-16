package app.plowmap.driver.voice

import android.content.Context
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.util.Log
import java.util.Locale

/**
 * Spoken turn-by-turn prompts. Cheap tablets sometimes ship without a speech engine, so every
 * call is a no-op until the engine reports it is ready, and failures never reach the caller.
 */
class VoiceGuide(context: Context) {

    private var tts: TextToSpeech? = null
    private var engineReady = false
    private var configured = false
    private var utteranceCounter = 0

    /** Whether the driver wants prompts spoken. */
    var enabled: Boolean = true
        set(value) {
            field = value
            if (!value) stop()
        }

    /** False when the tablet has no working speech engine. */
    val available: Boolean get() = engineReady

    init {
        tts = try {
            TextToSpeech(context.applicationContext) { status -> onInit(status) }
        } catch (e: RuntimeException) {
            Log.w(TAG, "No text-to-speech engine", e)
            null
        }
    }

    fun speak(text: String) {
        if (!enabled || text.isBlank()) return
        configure()
        val engine = tts ?: return
        if (!engineReady) return
        try {
            engine.speak(text, TextToSpeech.QUEUE_ADD, null, "plowmap-${++utteranceCounter}")
        } catch (e: RuntimeException) {
            Log.w(TAG, "Speech failed", e)
        }
    }

    fun stop() {
        try {
            tts?.stop()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not stop speech", e)
        }
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
        engineReady = false
    }

    private fun onInit(status: Int) {
        engineReady = status == TextToSpeech.SUCCESS
        if (!engineReady) Log.w(TAG, "Text-to-speech failed to start: $status")
        configure()
    }

    // Runs once the engine is ready; the init callback can arrive before the constructor returns.
    private fun configure() {
        val engine = tts ?: return
        if (!engineReady || configured) return
        configured = true
        try {
            // Instructions come from the server in English.
            val device = Locale.getDefault()
            val locale = if (device.language == Locale.ENGLISH.language) device else Locale.US
            val result = engine.setLanguage(locale)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(Locale.US)
            }
            engine.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not configure speech", e)
        }
    }

    private companion object {
        const val TAG = "PlowmapVoice"
    }
}
