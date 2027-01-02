package com.euronav.app

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.SystemClock
import android.widget.Toast
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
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
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.clickable
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // A hangerőgombok akkor is a navigáció hangját állítsák, amikor épp nem beszél.
        volumeControlStream = AudioManager.STREAM_MUSIC
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        useFastestDisplayMode()
        setContent { App() }
    }

    /** A térkép simább mozgásához a kijelző legnagyobb képfrissítését kérjük, változatlan felbontással. */
    private fun useFastestDisplayMode() {
        @Suppress("DEPRECATION")
        val display = windowManager.defaultDisplay
        val now = display.mode
        val best = display.supportedModes
            .filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
            .maxByOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
    }
}

private val AppTypography = Typography().run {
    copy(
        bodyLarge = bodyLarge.copy(fontFamily = AppFont, letterSpacing = 0.sp),
        bodyMedium = bodyMedium.copy(fontFamily = AppFont, letterSpacing = 0.sp),
        bodySmall = bodySmall.copy(fontFamily = AppFont),
        labelLarge = labelLarge.copy(fontFamily = AppFont),
        headlineSmall = headlineSmall.copy(fontFamily = AppFont),
    )
}

@Composable
private fun App() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("euronav", Context.MODE_PRIVATE) }
    var host by remember { mutableStateOf(prefs.getString("host", "") ?: "") }
    var mode by remember {
        mutableStateOf(ThemeMode.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: ThemeMode.AUTO)
    }
    val camera = remember { MapCamera() }
    val motion = remember { Motion() }
    var speedZoom by remember { mutableStateOf(prefs.getBoolean("speedZoom", true)) }
    // Kézi nagyítás után a sebességfüggő szünetel, amíg a ➤ gombbal vissza nem kapcsolják.
    var manualZoom by remember { mutableStateOf(false) }
    val frames = remember { intArrayOf(0) }
    val restWatch = remember { RestWatch() }
    var freeView by remember { mutableStateOf<FreeView?>(null) }
    var telemetry by remember { mutableStateOf(Telemetry()) }
    var link by remember { mutableStateOf(Link.DISCONNECTED) }
    var wifi by remember { mutableStateOf<WifiLink?>(null) }
    // Hálózatok, amelyeken ez a híd már elérhető volt.
    var knownNetworks by remember { mutableStateOf(prefs.getStringSet("networks", null).orEmpty().toSet()) }
    var showSettings by remember { mutableStateOf(host.isBlank()) }

    val scope = rememberCoroutineScope()
    val tiles = remember { TileStore(context.applicationContext, scope) }
    val navigator = remember { Navigator(context.applicationContext, scope) }
    val details = remember { MapDetails(context.applicationContext, scope) }
    var voice by remember {
        mutableStateOf(VoiceMode.entries.firstOrNull { it.name == prefs.getString("voice", null) } ?: VoiceMode.ALL)
    }
    val speaker = remember { Speaker(context.applicationContext) }
    val voiceGuide = remember { VoiceGuide() }
    DisposableEffect(Unit) {
        speaker.start()
        onDispose { speaker.stop() }
    }
    LaunchedEffect(speaker.state) {
        if (speaker.state == SpeechState.NO_ENGINE || speaker.state == SpeechState.NO_HUNGARIAN) {
            Toast.makeText(context, "Nincs magyar hang a felolvasóhoz: ⚙ → Hang beállítása", Toast.LENGTH_LONG).show()
        }
    }
    // Figyelmeztetés: ha a telefon nem tud magyarul beszélni, csippanás marad helyette.
    suspend fun warn(text: String, urgent: Boolean = false) {
        if (voice != VoiceMode.MUTE && !speaker.say(Phrase(text, urgent))) beep()
    }
    var showPicker by remember { mutableStateOf(false) }
    // A térképen kijelölt pont, amíg a felhasználó meg nem erősíti.
    var marked by remember { mutableStateOf<Destination?>(null) }
    val client = remember {
        BridgeClient(
            onFrame = { frame ->
                val it = restWatch.check(frame)
                val sent = if (it.sentMs > 0) it.sentMs.toDouble() else it.receivedMs
                motion.add(sent, it.receivedMs, it.x, it.z, it.heading)
                // A kiírt számoknak elég a fele ilyen sűrűn frissülni; a térkép a saját ütemében mozog.
                if (frames[0]++ % 2 == 0 || it.paused != telemetry.paused) telemetry = it
                navigator.update(it, tiles.cities)
                if (!it.paused) {
                    val phrase = voiceGuide.update(
                        navigator.route, navigator.guidance, it.speedKmh, navigator.target?.spoken.orEmpty(),
                    )
                    if (phrase != null && voice == VoiceMode.ALL) speaker.say(phrase)
                }
            },
            onLink = { link = it },
        )
    }
    // A másik játékos a saját hídján keresztül, ugyanazon a helyi hálózaton.
    var friendHost by remember { mutableStateOf(prefs.getString("friendHost", "") ?: "") }
    var friendName by remember { mutableStateOf(prefs.getString("friendName", "") ?: "") }
    var friend by remember { mutableStateOf<Telemetry?>(null) }
    var friendLink by remember { mutableStateOf(Link.DISCONNECTED) }
    var showFriend by remember { mutableStateOf(false) }
    val friendMotion = remember { Motion() }
    val friendFrames = remember { intArrayOf(0) }
    val friendClient = remember {
        BridgeClient(
            onFrame = {
                if (hasPlace(it)) {
                    friendMotion.add(if (it.sentMs > 0) it.sentMs.toDouble() else it.receivedMs, it.receivedMs, it.x, it.z, it.heading)
                    if (friendFrames[0]++ % 8 == 0 || friend == null) {
                        friend = it
                        if (link == Link.LIVE) navigator.friendAt(it, telemetry)
                    }
                } else {
                    friend = null
                }
            },
            onLink = {
                friendLink = it
                if (it != Link.LIVE) friend = null
            },
        )
    }
    DisposableEffect(friendHost, host) {
        // A saját gép címe ide tévedésből kerülne: magunkat ne mutassuk másik játékosként.
        friendClient.connect(if (friendHost == host) "" else friendHost)
        onDispose { friendClient.close() }
    }
    // A kijelző minden képkockájára: hol jár a kamion, és mennyire kell közelíteni.
    LaunchedEffect(Unit) {
        var before = 0L
        while (true) {
            withFrameNanos { now ->
                val seconds = (now - before) / 1e9
                before = now
                motion.at(now / 1e6)?.let { camera.pose = it }
                camera.friend = if (friend == null) null else friendMotion.at(now / 1e6)
                if (speedZoom && !manualZoom && freeView == null) {
                    camera.unitsPerDp = approachZoom(camera.unitsPerDp, zoomForSpeed(telemetry.speedKmh), seconds)
                }
            }
        }
    }
    val monitor = remember {
        WifiMonitor(context.applicationContext) {
            wifi = it
            client.reconnectNow()
            friendClient.reconnectNow()
        }
    }
    DisposableEffect(Unit) {
        monitor.start()
        onDispose { monitor.stop() }
    }

    DisposableEffect(host) {
        client.connect(host)
        onDispose { client.close() }
    }
    LaunchedEffect(link, wifi) {
        val seen = wifi?.fingerprint.orEmpty()
        if (link != Link.DISCONNECTED && seen.isNotEmpty() && seen !in knownNetworks) {
            // Átmeneti állapotból ne tanuljunk: a kapcsolatnak néhány másodpercig élnie kell.
            delay(5000)
            knownNetworks = knownNetworks + seen
            prefs.edit().putStringSet("networks", knownNetworks).apply()
        }
    }
    val problem = if (link == Link.DISCONNECTED && host.isNotBlank()) diagnose(host, wifi, knownNetworks) else null
    val wrongNetwork = problem == NetworkProblem.WRONG_NETWORK || problem == NetworkProblem.NO_WIFI
    LaunchedEffect(wrongNetwork) {
        if (wrongNetwork) {
            // Rövid váltásnál ne szóljon feleslegesen.
            delay(3000)
            warn("Nincs kapcsolat a számítógéppel. Rossz hálózaton van a telefon.")
        }
    }

    LaunchedEffect(host) { tiles.load(host) }
    LaunchedEffect(host) { navigator.load(host) }
    LaunchedEffect(host) { details.load(host) }
    LaunchedEffect(host) { details.loadShapes(host) }
    LaunchedEffect(host) { navigator.loadSigns(host) }
    LaunchedEffect(host) { navigator.loadPlaces(host) }
    LaunchedEffect(host) { navigator.loadLogos(host) }

    // Kameránként egyszer szól; ha a közelében is gyorsan hajtunk, még egyszer.
    val speedCamera = navigator.cameraDistance.takeIf { link == Link.LIVE }
    // Ha a kamera előtt álltunk meg (piros lámpa, rakodás), induláskor szól.
    val moving = telemetry.speedKmh > 5
    val warnedCamera = remember { intArrayOf(0) }
    LaunchedEffect(speedCamera != null, navigator.cameraNumber, moving) {
        if (speedCamera != null && moving && warnedCamera[0] != navigator.cameraNumber) {
            warnedCamera[0] = navigator.cameraNumber
            // Külön fut, hogy a közben megváltozó helyzet ne szakítsa félbe.
            if (voice != VoiceMode.MUTE) {
                scope.launch {
                    cameraAlarm()
                    speaker.say(Phrase(cameraText(telemetry)))
                }
            }
        }
    }
    val cameraDanger = speedCamera != null && speedCamera < 250 && isSpeeding(telemetry)
    LaunchedEffect(cameraDanger) {
        if (cameraDanger && voice != VoiceMode.MUTE) {
            cameraAlarm()
            speaker.say(Phrase("Lassíts!", urgent = true))
        }
    }

    val restOver = telemetry.restLeft <= 0
    LaunchedEffect(navigator.restNeed, restOver) {
        restText(navigator.restNeed, telemetry.restMinutes)?.let { warn(it) }
    }
    LaunchedEffect(navigator.fuelNotice) {
        navigator.fuelNotice?.let { warn(it.text) }
    }
    LaunchedEffect(navigator.arrived) {
        if (navigator.arrived && voice == VoiceMode.ALL) speaker.say(Phrase("Megérkeztél."))
    }
    val detourSaidAt = remember { longArrayOf(-60_000L) }
    LaunchedEffect(navigator.detours) {
        val now = SystemClock.elapsedRealtime()
        if (navigator.detours > 0 && voice == VoiceMode.ALL && now - detourSaidAt[0] > 20_000) {
            detourSaidAt[0] = now
            speaker.say(Phrase("Újratervezés.", urgent = true))
        }
    }

    // Átjárónként egyszer szól, amikor 600 méteren belülre érünk; álló kamionnál nem.
    val crossingAhead = link == Link.LIVE && navigator.crossingDistance != null
    LaunchedEffect(crossingAhead) {
        if (crossingAhead && telemetry.speedKmh > 5) warn("Figyelem, vasúti átjáró következik.")
    }

    val night = isNight(mode, telemetry.gameTime)
    SystemBarColors(night)
    MaterialTheme(colorScheme = if (night) darkColorScheme() else lightColorScheme(), typography = AppTypography) {
        NavigationScreen(
            telemetry = telemetry,
            link = link,
            problem = problem,
            wifi = wifi,
            host = host,
            tiles = tiles,
            navigator = navigator,
            details = details,
            night = night,
            camera = camera,
            onSettings = { showSettings = true },
            onDestination = { showPicker = true },
            marked = marked,
            onMark = { x, z ->
                val kind = navigator.places.firstOrNull { it.x == x && it.z == z }?.kind
                marked = Destination(destinationName(kind?.label ?: "Kijelölt pont", tiles.cities, x, z), x, z)
            },
            voice = voice,
            onVoice = {
                voice = VoiceMode.entries[(voice.ordinal + 1) % VoiceMode.entries.size]
                prefs.edit().putString("voice", voice.name).apply()
                speaker.silence()
                Toast.makeText(context, voice.label, Toast.LENGTH_SHORT).show()
            },
            freeView = freeView,
            onFreeView = { freeView = it },
            onZoomBy = { factor ->
                manualZoom = true
                camera.unitsPerDp = (camera.unitsPerDp / factor).coerceIn(CLOSEST_ZOOM, WIDEST_ZOOM)
            },
            canFollow = freeView != null || (speedZoom && manualZoom),
            onFollow = {
                freeView = null
                manualZoom = false
            },
            friend = friend,
            friendName = friendName.ifBlank { "Társ" },
            onFriend = { showFriend = true },
        )
        friend?.takeIf { showFriend }?.let { other ->
            val name = friendName.ifBlank { "Társ" }
            val following = navigator.destination?.friend == true
            FriendDialog(
                name = name,
                friend = other,
                me = telemetry,
                cities = tiles.cities,
                following = following,
                onFollow = {
                    navigator.goTo(if (following) null else Destination(name, other.x, other.z, friend = true))
                    showFriend = false
                    freeView = null
                },
                onShow = {
                    freeView = FreeView(other.x, other.z, camera.pose.heading)
                    showFriend = false
                },
                onDismiss = { showFriend = false },
            )
        }
        if (showPicker) {
            DestinationPicker(
                telemetry = telemetry,
                navigator = navigator,
                cities = tiles.cities,
                onPick = {
                    navigator.goTo(it)
                    showPicker = false
                    freeView = null
                },
                onDismiss = { showPicker = false },
            )
        }
        marked?.let { point ->
            AlertDialog(
                onDismissRequest = { marked = null },
                title = { Text("Ide navigáljak?") },
                text = { Text(point.name) },
                confirmButton = {
                    TextButton(onClick = {
                        navigator.goTo(point)
                        marked = null
                        freeView = null
                    }) { Text("Indulás") }
                },
                dismissButton = { TextButton(onClick = { marked = null }) { Text("Mégse") } },
            )
        }
        if (showSettings) {
            SettingsDialog(
                host = host,
                mode = mode,
                speedZoom = speedZoom,
                speaker = speaker,
                friendHost = friendHost,
                friendName = friendName,
                friendLink = friendLink,
                onDismiss = { showSettings = false },
                onSave = { newHost, newMode, newSpeedZoom, newFriendHost, newFriendName ->
                    friendHost = newFriendHost
                    friendName = newFriendName
                    prefs.edit().putString("friendHost", newFriendHost).putString("friendName", newFriendName).apply()
                    speedZoom = newSpeedZoom
                    manualZoom = false
                    prefs.edit().putBoolean("speedZoom", newSpeedZoom).apply()
                    if (newHost != host) {
                        knownNetworks = emptySet()
                        prefs.edit().remove("networks").apply()
                    }
                    host = newHost
                    mode = newMode
                    prefs.edit().putString("host", newHost).putString("mode", newMode.name).apply()
                    showSettings = false
                },
            )
        }
    }
}

/** Feltűnő, váltakozó hangú riasztás: más, mint a többi jelzés csippanása. */
private suspend fun cameraAlarm() {
    try {
        val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 100)
        try {
            repeat(4) {
                tone.startTone(ToneGenerator.TONE_DTMF_D, 140)
                delay(150)
                tone.startTone(ToneGenerator.TONE_DTMF_1, 140)
                delay(150)
            }
        } finally {
            tone.release()
        }
    } catch (e: RuntimeException) {
        // Foglalt hangeszköz: marad a képernyős figyelmeztetés.
    }
}

/** Kétszer csippan, hogy vezetés közben is feltűnjön. */
private suspend fun beep() {
    try {
        val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 90)
        try {
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 400)
            delay(600)
        } finally {
            tone.release()
        }
    } catch (e: RuntimeException) {
        // Foglalt hangeszköz: marad a képernyős figyelmeztetés.
    }
}

@Composable
private fun SettingsDialog(
    host: String,
    mode: ThemeMode,
    speedZoom: Boolean,
    speaker: Speaker,
    friendHost: String,
    friendName: String,
    friendLink: Link,
    onDismiss: () -> Unit,
    onSave: (String, ThemeMode, Boolean, String, String) -> Unit,
) {
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    var draftHost by remember { mutableStateOf(host) }
    var draftMode by remember { mutableStateOf(mode) }
    var draftFriendHost by remember { mutableStateOf(friendHost) }
    var draftFriendName by remember { mutableStateOf(friendName) }
    var draftZoom by remember { mutableStateOf(speedZoom) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Beállítások · v$version") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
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
                Row(
                    modifier = Modifier.clickable { draftZoom = !draftZoom },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = draftZoom, onCheckedChange = { draftZoom = it })
                    Text("Sebességfüggő nagyítás")
                }
                OutlinedTextField(
                    value = draftFriendName,
                    onValueChange = { draftFriendName = it },
                    label = { Text("Másik játékos neve") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = draftFriendHost,
                    onValueChange = { draftFriendHost = it },
                    label = { Text("A másik gép IP-címe (üres: nincs)") },
                    singleLine = true,
                )
                if (friendHost.isNotBlank()) {
                    Text(
                        when {
                            friendHost == host -> "Ez a saját géped címe, a másikét add meg."
                            friendLink == Link.LIVE -> "A másik játékos gépe: kapcsolódva."
                            friendLink == Link.WAITING_FOR_GAME -> "A másik gép elérhető, de nem jön adat a játékából."
                            else -> "A másik gép most nem érhető el. Ott is futnia kell a játéknak és a hídnak."
                        },
                    )
                }
                when (speaker.state) {
                    SpeechState.STARTING, SpeechState.READY -> Unit
                    SpeechState.NO_ENGINE -> Text("Ezen a telefonon nincs beszédfelolvasó.")
                    SpeechState.NO_HUNGARIAN -> Text("Nincs letöltve magyar hang a felolvasóhoz.")
                }
                Row {
                    TextButton(onClick = {
                        // Újraindítva a közben letöltött hangot is észreveszi.
                        speaker.start { speaker.say(Phrase("300 méter múlva fordulj jobbra.")) }
                    }) { Text("Hang kipróbálása") }
                    TextButton(onClick = { speaker.openSettings() }) { Text("Hang beállítása") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(cleanHost(draftHost), draftMode, draftZoom, cleanHost(draftFriendHost), draftFriendName.trim()) }) { Text("Mentés") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Mégse") } },
    )
}
