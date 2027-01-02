package android.media

import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.AVFAudio.AVAudioPlayer
import platform.Foundation.NSData
import platform.Foundation.create

object AudioManager {
    const val STREAM_MUSIC = 3
}

/** Két összekevert hangból álló jelzések, mint az Android hangképzője. */
class ToneGenerator(@Suppress("UNUSED_PARAMETER") stream: Int, private val volume: Int) {
    private var player: AVAudioPlayer? = null

    fun startTone(tone: Int, millis: Int): Boolean {
        val (low, high) = when (tone) {
            TONE_DTMF_1 -> 697.0 to 1209.0
            TONE_DTMF_D -> 941.0 to 1633.0
            else -> 400.0 to 1200.0
        }
        val data = wave(low, high, millis)
        com.euronav.app.useSpeakerForGuidance()
        sounding = true
        player = AVAudioPlayer(data, null).also {
            it.volume = volume / 100f
            it.play()
        }
        return true
    }

    fun release() {
        player?.stop()
        player = null
        sounding = false
    }

    private fun wave(low: Double, high: Double, millis: Int): NSData {
        val count = RATE * millis / 1000
        val bytes = ByteArray(44 + count * 2)
        fun int(at: Int, value: Int, size: Int) {
            for (i in 0 until size) bytes[at + i] = (value shr (8 * i)).toByte()
        }
        "RIFF".encodeToByteArray().copyInto(bytes, 0)
        int(4, 36 + count * 2, 4)
        "WAVEfmt ".encodeToByteArray().copyInto(bytes, 8)
        int(16, 16, 4)
        int(20, 1, 2)
        int(22, 1, 2)
        int(24, RATE, 4)
        int(28, RATE * 2, 4)
        int(32, 2, 2)
        int(34, 16, 2)
        "data".encodeToByteArray().copyInto(bytes, 36)
        int(40, count * 2, 4)
        for (i in 0 until count) {
            val t = i.toDouble() / RATE
            // Rövid fel- és lefutás, hogy ne pattanjon.
            val edge = min(1.0, min(i, count - i) / (RATE * 0.005))
            int(44 + 2 * i, ((sin(2 * PI * low * t) + sin(2 * PI * high * t)) * 0.45 * edge * 32767).toInt(), 2)
        }
        return bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.convert()) }
    }

    companion object {
        /** Amíg jelez, a felolvasó nem kapcsolhatja ki a hangot. */
        internal var sounding = false
            private set

        private const val RATE = 22050
        const val TONE_DTMF_1 = 1
        const val TONE_DTMF_D = 15
        const val TONE_PROP_BEEP2 = 28
    }
}
