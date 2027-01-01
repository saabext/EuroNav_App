package android.widget

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Rövid felirat a képernyő alján; a felület (MainViewController) rajzolja ki. */
class Toast private constructor(val text: String, val millis: Long) {
    fun show() {
        current = this
    }

    companion object {
        const val LENGTH_SHORT = 0
        const val LENGTH_LONG = 1

        var current by mutableStateOf<Toast?>(null)

        @Suppress("UNUSED_PARAMETER")
        fun makeText(context: Context, text: String, length: Int): Toast = Toast(text, if (length == LENGTH_LONG) 3500 else 2000)
    }
}
