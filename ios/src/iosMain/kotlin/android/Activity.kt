package androidx.activity

import android.content.Context
import android.os.Bundle
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable

open class ComponentActivity : Context() {
    val window = Window()
    val windowManager = WindowManager()
    var volumeControlStream = 0
    internal var content: @Composable () -> Unit = {}

    protected open fun onCreate(savedInstanceState: Bundle?) = Unit

    /** Az Android indítását végzi el; a kirajzolandó felületet adja vissza. */
    fun launch(): @Composable () -> Unit {
        onCreate(null)
        return content
    }
}

fun ComponentActivity.enableEdgeToEdge() = Unit
