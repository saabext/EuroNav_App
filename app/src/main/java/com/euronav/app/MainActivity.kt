package com.euronav.app

import android.content.Context
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { App() }
    }
}

@Composable
private fun App() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("euronav", Context.MODE_PRIVATE) }
    var host by remember { mutableStateOf(prefs.getString("host", "") ?: "") }
    var mode by remember {
        mutableStateOf(ThemeMode.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: ThemeMode.AUTO)
    }
    var unitsPerDp by remember { mutableStateOf(1.0) }
    var freeView by remember { mutableStateOf<FreeView?>(null) }
    var telemetry by remember { mutableStateOf(Telemetry()) }
    var connected by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(host.isBlank()) }

    val scope = rememberCoroutineScope()
    val tiles = remember { TileStore(context.applicationContext, scope) }
    val navigator = remember { Navigator(context.applicationContext, scope) }
    val client = remember {
        BridgeClient(
            onFrame = {
                telemetry = it
                navigator.update(it, tiles.cities)
            },
            onConnected = { connected = it },
        )
    }

    DisposableEffect(host) {
        client.connect(host)
        onDispose { client.close() }
    }
    LaunchedEffect(host) { tiles.load(host) }
    LaunchedEffect(host) { navigator.load(host) }

    val night = isNight(mode, telemetry.gameTime)
    MaterialTheme(colorScheme = if (night) darkColorScheme() else lightColorScheme()) {
        NavigationScreen(
            telemetry = telemetry,
            connected = connected,
            tiles = tiles,
            navigator = navigator,
            night = night,
            unitsPerDp = unitsPerDp,
            onZoomIn = { unitsPerDp = (unitsPerDp / 1.4).coerceAtLeast(0.25) },
            onZoomOut = { unitsPerDp = (unitsPerDp * 1.4).coerceAtMost(8.0) },
            onSettings = { showSettings = true },
            freeView = freeView,
            onFreeView = { freeView = it },
            onZoomBy = { factor -> unitsPerDp = (unitsPerDp / factor).coerceIn(0.25, 8.0) },
        )
        if (showSettings) {
            SettingsDialog(
                host = host,
                mode = mode,
                onDismiss = { showSettings = false },
                onSave = { newHost, newMode ->
                    host = newHost
                    mode = newMode
                    prefs.edit().putString("host", newHost).putString("mode", newMode.name).apply()
                    showSettings = false
                },
            )
        }
    }
}

@Composable
private fun SettingsDialog(
    host: String,
    mode: ThemeMode,
    onDismiss: () -> Unit,
    onSave: (String, ThemeMode) -> Unit,
) {
    var draftHost by remember { mutableStateOf(host) }
    var draftMode by remember { mutableStateOf(mode) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Beállítások") },
        text = {
            Column {
                OutlinedTextField(
                    value = draftHost,
                    onValueChange = { draftHost = it },
                    label = { Text("PC IP-címe (pl. 192.168.1.20)") },
                    singleLine = true,
                )
                ThemeMode.entries.forEach { option ->
                    Row(
                        modifier = Modifier.clickable { draftMode = option },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = draftMode == option, onClick = { draftMode = option })
                        Text(option.label)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(cleanHost(draftHost), draftMode) }) { Text("Mentés") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Mégse") } },
    )
}
