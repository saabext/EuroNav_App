package com.euronav.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun NavigationScreen(
    telemetry: Telemetry,
    link: Link,
    problem: NetworkProblem?,
    wifi: WifiLink?,
    host: String,
    tiles: TileStore,
    navigator: Navigator,
    details: MapDetails,
    night: Boolean,
    camera: MapCamera,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onSettings: () -> Unit,
    onDestination: () -> Unit,
    marked: Destination?,
    onMark: (Double, Double) -> Unit,
    voice: VoiceMode,
    onVoice: () -> Unit,
    freeView: FreeView?,
    onFreeView: (FreeView?) -> Unit,
    onZoomBy: (Float) -> Unit,
    canFollow: Boolean,
    onFollow: () -> Unit,
    /** A másik játékos adatai; null, ha nincs beállítva vagy épp nem játszik. */
    friend: Telemetry?,
    friendName: String,
    onFriend: () -> Unit,
) {
    val colors = palette(night)
    val connected = link == Link.LIVE
    var showJob by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        MapView(camera, tiles, details, navigator.graph, navigator.signs, navigator.route, navigator.segment, night, freeView, onFreeView, onZoomBy, navigator.logos, navigator.places, marked ?: navigator.destination?.takeIf { !it.friend || friend == null }, friendName, onMark)

        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
            val place = remember(tiles.cities, telemetry.x, telemetry.z) {
                placeName(tiles.cities, telemetry.x, telemetry.z)
            }
            val notice = navigator.status
            Column(Modifier.align(Alignment.TopCenter), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (link != Link.LIVE) {
                    ConnectionCard(link, problem, wifi, host, colors, Modifier)
                } else {
                    TopCard(
                        telemetry, tiles.info != null, tiles.error, notice, navigator.guidance, navigator.target, place, colors,
                        Modifier,
                    )
                    navigator.cameraDistance?.let { CameraWarning(it, telemetry) }
                    navigator.crossingDistance?.let { CrossingWarning(it) }
                    if (navigator.restNeed != RestNeed.NONE) {
                        RestNotice(telemetry, navigator.restNeed, navigator.route, navigator.restDistance)
                    }
                }
            }

            Column(
                modifier = Modifier.align(Alignment.CenterEnd),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RoundButton("+", "Nagyítás", colors, onZoomIn)
                RoundButton("−", "Kicsinyítés", colors, onZoomOut)
                RoundButton("📍", "Cél kiválasztása", colors, onDestination)
                RoundButton("📦", "Fuvar adatai", colors) { showJob = !showJob }
                RoundButton(voice.symbol, "Hang: ${voice.label}", colors, onVoice)
                RoundButton("⚙", "Beállítások", colors, onSettings)
                if (canFollow) {
                    RoundButton("➤", "Vissza a kamionhoz", colors, onFollow)
                }
            }

            if (showJob) {
                JobPanel(
                    telemetry, navigator.restDistance, colors, { showJob = false },
                    Modifier.align(Alignment.CenterEnd).padding(end = 60.dp),
                )
            }

            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                if (connected) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        if (friend != null) {
                            FriendChip(friendName, friend, telemetry, camera, freeView, colors, onFriend)
                        } else {
                            Spacer(Modifier.width(1.dp))
                        }
                        SpeedRow(telemetry, colors, Modifier)
                    }
                    Spacer(Modifier.height(10.dp))
                }
                BottomBar(telemetry, connected, colors)
            }
        }
    }
}

@Composable
private fun TopCard(
    telemetry: Telemetry,
    hasMap: Boolean,
    mapError: String?,
    routeNotice: String?,
    guidance: Guidance?,
    target: JobTarget?,
    place: String?,
    colors: Palette,
    modifier: Modifier,
) {
    val title: String
    val detail: String
    when {
        !hasMap -> {
            title = "Térkép betöltése"
            detail = "A híd mellett kell lennie a tiles mappának."
        }
        else -> {
            title = place ?: "Országúton"
            detail = when {
                telemetry.paused -> "A játék szünetel"
                target != null -> target.label
                else -> "Nincs aktív fuvar"
            }
        }
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .shadow(8.dp, RoundedCornerShape(22.dp))
            .background(colors.top, RoundedCornerShape(22.dp))
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        if (hasMap && guidance != null) {
            ManeuverContent(guidance, target?.label.orEmpty())
        } else {
            Text(title, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
            Text(detail, color = Color(0xFFD5DCEC), fontSize = 15.sp)
        }
        if (routeNotice != null) {
            Text(routeNotice, color = Color(0xFF8FC2FF), fontSize = 13.sp)
        }
        if (mapError != null) {
            Text(mapError, color = Color(0xFFFFC53D), fontSize = 12.sp)
        }
    }
}

/** Sebességmérő kamera 600 méteren belül; gyorshajtáskor pirosra vált. */
@Composable
private fun CameraWarning(distance: Double, telemetry: Telemetry) {
    val shape = RoundedCornerShape(18.dp)
    val tooFast = isSpeeding(telemetry)
    val ink = if (tooFast) Color.White else Color(0xFF14181F)
    Row(
        modifier = Modifier
            .shadow(8.dp, shape)
            .background(if (tooFast) Color(0xFFB3261E) else Color(0xFFFFB020), shape)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Canvas(Modifier.size(44.dp)) { speedCamera(center, size.minDimension * 0.48f) }
        Column {
            Text("Sebességmérő kamera van előtted", color = ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
            val limit = telemetry.speedLimitKmh.roundToInt()
            Text(
                formatDistance(distance) + (if (tooFast) " · Lassíts $limit km/h-ra!" else ""),
                color = ink,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** A játék kijelzőin használt (felnagyított) kilométer, hogy a hátralévő úttal összevethető legyen. */
private fun mapKilometers(meters: Double): Int = (meters * MAP_SCALE / 1000).roundToInt()

/** A vezetési idő két órán belül lejár. */
@Composable
private fun RestNotice(telemetry: Telemetry, need: RestNeed, route: Route?, distance: Double?) {
    val left = telemetry.restMinutes
    val title = if (left <= 0) "Lejárt a vezetési idő!" else "Vezetési idő: még ${formatDuration(left.roundToInt())}"
    val detail = when {
        need == RestNeed.WARN && route == null -> "Hamarosan pihenned kell"
        need == RestNeed.WARN -> "A fuvar előbb kész, nem tervezek pihenőt"
        route?.stop != null && distance != null -> {
            val minutes = driveMinutes(distance, telemetry)
            val late = if (minutes > left) ", de csak a lejárat után" else ""
            "Pihenő betervezve: ${mapKilometers(distance)} km, kb. ${formatDuration(minutes.roundToInt())}$late"
        }
        else -> "Pihenőt keresek az útvonalon…"
    }
    val late = left <= 0
    val planned = need == RestNeed.PLAN && !late
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier
            .shadow(6.dp, shape)
            .background(if (late) Color(0xFFB3261E) else if (planned) Color(0xFF1558C0) else Color(0xFFFFB74D), shape)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        val ink = if (late || planned) Color.White else Color(0xFF14181F)
        Text(title, color = ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
        Text(detail, color = ink, fontSize = 14.sp)
    }
}

/** Vasúti átjáró 600 méteren belül. */
@Composable
private fun CrossingWarning(distance: Double) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = Modifier
            .shadow(6.dp, shape)
            .background(Color(0xFFFFD23D), shape)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Canvas(Modifier.size(36.dp)) { levelCrossing(center, size.minDimension * 0.44f) }
        Column {
            Text("Vasúti átjáró", color = Color(0xFF14181F), fontSize = 18.sp, fontWeight = FontWeight.ExtraBold)
            Text(formatDistance(distance), color = Color(0xFF14181F), fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun RoundButton(symbol: String, label: String, colors: Palette, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .shadow(4.dp, CircleShape)
            .clip(CircleShape)
            .background(colors.card)
            .clickable(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(symbol, color = colors.ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
    }
}

/** Az alsó sáv fölött, jobb oldalon: korlátozás és sebesség; gyorshajtáskor piros. */
@Composable
private fun SpeedRow(telemetry: Telemetry, colors: Palette, modifier: Modifier) {
    val limit = telemetry.speedLimitKmh.roundToInt()
    val speed = abs(telemetry.speedKmh).roundToInt()
    val shape = RoundedCornerShape(18.dp)
    val tooFast = isSpeeding(telemetry)
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (limit > 0) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .background(Color.White, CircleShape)
                    .border(6.dp, Color(0xFFD92D27), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text("$limit", color = Color(0xFF111A2E), fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
        Column(
            modifier = Modifier
                .size(width = 72.dp, height = 56.dp)
                .shadow(6.dp, shape)
                .background(if (tooFast) Color(0xFFB3261E) else colors.card, shape),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("$speed", color = if (tooFast) Color.White else colors.ink, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
            Text("km/h", color = if (tooFast) Color.White else colors.sub, fontSize = 11.sp)
        }
    }
}
