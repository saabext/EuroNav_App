package com.euronav.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

enum class SpeechState { STARTING, READY, NO_ENGINE, NO_HUNGARIAN }

/** A telefon felolvasója magyar hanggal; beszéd közben a telefon többi hangját lehalkítja. */
class Speaker(private val context: Context) {
    var state by mutableStateOf(SpeechState.STARTING)
        private set

    private val sound = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(sound)
        .build()
    private var engine: TextToSpeech? = null
    private var number = 0

    /** Az utoljára sorba tett mondat; ha ez véget ért, visszaadjuk a hangot. */
    @Volatile
    private var last = ""

    val ready: Boolean get() = state == SpeechState.READY

    /** Elindítja vagy (hang telepítése után) újraindítja a felolvasót. */
    fun start(onReady: () -> Unit = {}) {
        stop()
        state = SpeechState.STARTING
        var created: TextToSpeech? = null
        created = TextToSpeech(context) { status ->
            val tts = created
            if (tts != null && tts === engine) {
                state = if (status == TextToSpeech.SUCCESS) prepare(tts) else SpeechState.NO_ENGINE
                if (ready) onReady()
            } else if (tts == null) {
                // Egyes telefonokon már a létrehozás közben jelez, ha nincs felolvasó.
                state = SpeechState.NO_ENGINE
            }
        }
        engine = created
    }

    private fun prepare(tts: TextToSpeech): SpeechState {
        val hungarian = Locale("hu", "HU")
        if (tts.setLanguage(hungarian) < TextToSpeech.LANG_AVAILABLE) return SpeechState.NO_HUNGARIAN
        try {
            // Ha a beállított hang internetet igényelne, a letöltöttet választjuk.
            val chosen = tts.voice
            if (chosen == null || chosen.isNetworkConnectionRequired) {
                tts.voices.orEmpty()
                    .filter { it.locale.language == hungarian.language && !it.isNetworkConnectionRequired }
                    .filter { TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
                    .maxByOrNull { it.quality }
                    ?.let { tts.voice = it }
            }
        } catch (e: RuntimeException) {
            // Marad a felolvasó alapértelmezett magyar hangja.
        }
        tts.setAudioAttributes(sound)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) = finished(id)
            override fun onStop(id: String?, interrupted: Boolean) = finished(id)

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) = finished(id)
            override fun onError(id: String?, errorCode: Int) = finished(id)
        })
        return SpeechState.READY
    }

    private fun finished(id: String?) {
        if (id == last) audio.abandonAudioFocusRequest(focus)
    }

    /** Igaz, ha a mondat elhangzik; hamisnál a hívó csippanhat helyette. */
    fun say(phrase: Phrase): Boolean {
        val tts = engine
        if (!ready || tts == null) return false
        val id = "euronav${number++}"
        last = id
        audio.requestAudioFocus(focus)
        val queue = if (phrase.urgent) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        val ok = tts.speak(phrase.text, queue, Bundle.EMPTY, id) == TextToSpeech.SUCCESS
        if (!ok) audio.abandonAudioFocusRequest(focus)
        return ok
    }

    fun silence() {
        engine?.stop()
        audio.abandonAudioFocusRequest(focus)
    }

    fun stop() {
        val old = engine ?: return
        engine = null
        old.stop()
        old.shutdown()
        audio.abandonAudioFocusRequest(focus)
    }

    /** A telefon felolvasó-beállításai, ahol a magyar hang letölthető. */
    fun openSettings() {
        for (action in listOf("com.android.settings.TTS_SETTINGS", TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)) {
            try {
                context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (e: ActivityNotFoundException) {
                // Próbáljuk a következőt.
            }
        }
    }
}
