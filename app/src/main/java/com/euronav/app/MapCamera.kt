package com.euronav.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Amit képkockánként változtatunk. Csak rajzolás közben olvassuk, így a mozgáshoz nem kell
 * újraépíteni a képernyőt, csak újrarajzolni a térképet.
 */
class MapCamera {
    var pose by mutableStateOf(Pose())
    var unitsPerDp by mutableDoubleStateOf(1.0)
}
