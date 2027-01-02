package com.euronav.app

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionDuckOthers
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionModeVoicePrompt
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.AVSpeechBoundary
import platform.AVFAudio.AVSpeechSynthesisVoice
import platform.AVFAudio.AVSpeechSynthesizer
import platform.AVFAudio.AVSpeechSynthesizerDelegateProtocol
import platform.AVFAudio.AVSpeechUtterance
import platform.AVFAudio.AVSpeechUtteranceDefaultSpeechRate
import platform.AVFAudio.setActive
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

enum class SpeechState { STARTING, READY, NO_ENGINE, NO_HUNGARIAN }

/** A navigáció hangja a néma kapcsolónál is szól, és a többi alkalmazás hangját csak lehalkítja. */
internal fun useSpeakerForGuidance() {
    AVAudioSession.sharedInstance().setCategory(
        AVAudioSessionCategoryPlayback, AVAudioSessionModeVoicePrompt, AVAudioSessionCategoryOptionDuckOthers, null,
    )
    AVAudioSession.sharedInstance().setActive(true, null)
}

/** Az iPhone felolvasója magyar hanggal; ugyanazt nyújtja a közös kódnak, mint az Android-app Speaker osztálya. */
class Speaker(private val context: Context) {
    var state by mutableStateOf(SpeechState.STARTING)
        private set

    val ready: Boolean get() = state == SpeechState.READY

    private val engine = AVSpeechSynthesizer()
    private var voice: AVSpeechSynthesisVoice? = null
    private val watcher = object : NSObject(), AVSpeechSynthesizerDelegateProtocol {
        override fun speechSynthesizer(synthesizer: AVSpeechSynthesizer, didFinishSpeechUtterance: AVSpeechUtterance) = release()
    }

    fun start(onReady: () -> Unit = {}) {
        engine.delegate = watcher
        // A letöltött, jobb minőségű hang előnyt élvez a beépítettel szemben.
        voice = AVSpeechSynthesisVoice.speechVoices().filterIsInstance<AVSpeechSynthesisVoice>()
            .filter { it.language.startsWith("hu") }
            .maxByOrNull { it.quality }
            ?: AVSpeechSynthesisVoice.voiceWithLanguage("hu-HU")
        state = if (voice == null) SpeechState.NO_HUNGARIAN else SpeechState.READY
        if (ready) onReady()
    }

    /** Igaz, ha a mondat elhangzik; hamisnál a hívó csippanhat helyette. */
    fun say(phrase: Phrase): Boolean {
        if (!ready) return false
        useSpeakerForGuidance()
        if (phrase.urgent) engine.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
        engine.speakUtterance(
            AVSpeechUtterance.speechUtteranceWithString(phrase.text).also {
                it.voice = voice
                it.rate = AVSpeechUtteranceDefaultSpeechRate
            },
        )
        return true
    }

    fun silence() {
        engine.stopSpeakingAtBoundary(AVSpeechBoundary.AVSpeechBoundaryImmediate)
        release()
    }

    fun stop() = silence()

    /** Ha már nem beszélünk, a többi alkalmazás hangja visszaerősödhet. */
    private fun release() {
        dispatch_async(dispatch_get_main_queue()) {
            if (!engine.speaking && !android.media.ToneGenerator.sounding) {
                AVAudioSession.sharedInstance().setActive(false, AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation, null)
            }
        }
    }

    fun openSettings() {
        Toast.makeText(
            context,
            "iPhone: Beállítások → Kisegítő lehetőségek → Beszélt tartalom → Hangok → Magyar",
            Toast.LENGTH_LONG,
        ).show()
    }
}
