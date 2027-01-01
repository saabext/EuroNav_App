package com.euronav.app

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.coroutines.delay
import platform.Foundation.NSProcessInfo
import platform.UIKit.UIViewController

/** Az iPhone-app belépési pontja: az Android-app MainActivity-je adja a teljes felületet. */
fun mainViewController(): UIViewController {
    val activity = MainActivity()
    val content = activity.launch()
    return ComposeUIViewController {
        CompositionLocalProvider(LocalContext provides activity) {
            Box(Modifier.fillMaxSize()) {
                content()
                ToastText()
                if (testing) ClockCheck()
            }
        }
    }
}

@Composable
private fun ToastText() {
    val toast = Toast.current ?: return
    LaunchedEffect(toast) {
        delay(toast.millis)
        if (Toast.current === toast) Toast.current = null
    }
    Box(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), contentAlignment = Alignment.BottomCenter) {
        Text(
            toast.text,
            color = Color.White,
            modifier = Modifier.background(Color(0xE6303340), RoundedCornerShape(20.dp)).padding(horizontal = 18.dp, vertical = 10.dp),
        )
    }
}

private val testing = NSProcessInfo.processInfo.environment["EURONAV_TESZT"] != null

/** Próbához: a képkockák órája és a beérkezés órája ugyanaz legyen, különben csúszna a térkép mozgása. */
@Composable
private fun ClockCheck() {
    LaunchedEffect(Unit) {
        repeat(5) {
            delay(1000)
            val before = withFrameNanos { it }
            var frames = 0
            var last = before
            while (last - before < 1_000_000_000) {
                last = withFrameNanos { it }
                frames++
            }
            println("TESZT óraeltérés ${(last - System.nanoTime()) / 1_000_000} ms, $frames képkocka/s")
        }
    }
}
