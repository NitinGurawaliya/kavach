package app.kavach.guard.data

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Speaks Hindi (hi-IN) with Android TextToSpeech, falling back to English. */
class Speaker(context: Context) : TextToSpeech.OnInitListener {
    private val tts = TextToSpeech(context.applicationContext, this)
    private var ready = false
    private var pending: String? = null

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            DebugLog.log("tts: init failed ($status)")
            return
        }
        val r = tts.setLanguage(Locale("hi", "IN"))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            DebugLog.log("tts: Hindi voice not available, using default")
            tts.setLanguage(Locale.getDefault())
        }
        tts.setSpeechRate(0.85f) // a little slower for elderly listeners
        ready = true
        pending?.let { speak(it) }
        pending = null
    }

    fun speak(text: String) {
        if (!ready) { pending = text; return }
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "kavach")
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
    }
}
