package android.view

import platform.UIKit.UIApplication

class WindowManager {
    class LayoutParams {
        var preferredDisplayModeId = 0

        companion object {
            const val FLAG_KEEP_SCREEN_ON = 128
        }
    }

    val defaultDisplay = Display()
}

/** A legnagyobb képfrissítést az Info.plist engedélyezi (CADisableMinimumFrameDurationOnPhone). */
class Display {
    class Mode(val modeId: Int, val physicalWidth: Int, val physicalHeight: Int, val refreshRate: Float)

    val mode = Mode(0, 0, 0, 60f)
    val supportedModes: Array<Mode> = arrayOf(mode)
}

class Window {
    var attributes = WindowManager.LayoutParams()

    fun addFlags(flags: Int) {
        if (flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0) UIApplication.sharedApplication.idleTimerDisabled = true
    }
}
