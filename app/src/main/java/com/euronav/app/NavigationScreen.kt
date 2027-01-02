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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
                    navigator.cameraDistance?.let { CameraWarning(it, telemetry, colors) }
                    navigator.crossingDistance?.let { CrossingWarning(it, colors) }
                    if (navigator.restNeed != RestNeed.NONE) {
                        RestNotice(telemetry, navigator.restNeed, navigator.route, navigator.restDistance, colors)
                    }
                }
            }

            Column(
                modifier = Modifier.align(BiasAlignment(1f, 0.22f)),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                RoundButton("Cél kiválasztása", colors, onDestination) { targetIcon(colors.accent) }
                RoundButton("Fuvar adatai", colors, { showJob = !showJob }) { boxIcon(colors.icon) }
                RoundButton("Hang: ${voice.label}", colors, onVoice) { speakerIcon(colors.icon, voice) }
                RoundButton("Beállítások", colors, onSettings) { gearIcon(colors.icon) }
                if (canFollow) RoundButton("Vissza a kamionhoz", colors, onFollow) { followIcon(Color(0xFFF58A1F)) }
            }

            if (showJob) {
                JobPanel(
                    telemetry, navigator.restDistance, colors, { showJob = false },
                    Modifier.align(Alignment.CenterEnd).padding(end = 62.dp),
                )
            }

            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                if (connected) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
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
            .glass(colors, 18.dp)
            .padding(horizontal = 22.dp, vertical = 14.dp),
    ) {
        if (hasMap && guidance != null) {
            ManeuverContent(guidance, target?.label.orEmpty(), colors)
        } else {
            Text(title, color = colors.ink, fontSize = 27.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold)
            Text(detail, color = colors.sub, fontSize = 16.sp, lineHeight = 21.sp)
        }
        if (routeNotice != null) {
            Text(routeNotice, color = colors.notice, fontSize = 13.sp, lineHeight = 17.sp)
        }
        if (mapError != null) {
            Text(mapError, color = colors.alert, fontSize = 12.sp, lineHeight = 16.sp)
        }
    }
}

/** Figyelmeztető lap a kanyarjelzés alatt: sárga, veszélynél piros. */
private fun Modifier.warningPanel(colors: Palette, danger: Boolean): Modifier =
    (if (danger) panel(AlarmRed, AlarmRed, Color(0x66FFFFFF), 18.dp) else panel(colors.warning, colors.warning, colors.warningRim, 18.dp))
        .padding(horizontal = 14.dp, vertical = 11.dp)

/** Sebességmérő kamera 600 méteren belül; gyorshajtáskor pirosra vált. */
@Composable
private fun CameraWarning(distance: Double, telemetry: Telemetry, colors: Palette) {
    val tooFast = isSpeeding(telemetry)
    val ink = if (tooFast) Color.White else WarningInk
    Row(
        modifier = Modifier.warningPanel(colors, tooFast),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Canvas(Modifier.size(44.dp)) { speedCamera(center, size.minDimension * 0.48f) }
        Column {
            Text("Sebességmérő kamera", color = ink, fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
            val limit = telemetry.speedLimitKmh.roundToInt()
            Text(
                formatDistance(distance) + (if (tooFast) " · Lassíts $limit km/h-ra!" else ""),
                color = ink,
                fontSize = 18.sp,
                lineHeight = 23.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** A játék kijelzőin használt (felnagyított) kilométer, hogy a hátralévő úttal összevethető legyen. */
private fun mapKilometers(meters: Double): Int = (meters * MAP_SCALE / 1000).roundToInt()

/** A vezetési idő két órán belül lejár. */
@Composable
private fun RestNotice(telemetry: Telemetry, need: RestNeed, route: Route?, distance: Double?, colors: Palette) {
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
    val blue = Color(0xF51558C0)
    Column(
        if (planned) {
            Modifier.panel(blue, blue, Color(0xFF4A8BEA), 18.dp).padding(horizontal = 14.dp, vertical = 11.dp)
        } else {
            Modifier.warningPanel(colors, late)
        },
    ) {
        val ink = if (late || planned) Color.White else WarningInk
        Text(title, color = ink, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold)
        Text(detail, color = ink, fontSize = 15.sp, lineHeight = 20.sp)
    }
}

/** Vasúti átjáró 600 méteren belül. */
@Composable
private fun CrossingWarning(distance: Double, colors: Palette) {
    Row(
        modifier = Modifier
            .warningPanel(colors, danger = false)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Canvas(Modifier.size(42.dp)) { levelCrossing(center, size.minDimension * 0.46f, fill = null) }
        Column {
            Text("Vasúti átjáró", color = WarningInk, fontSize = 22.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold)
            Text(formatDistance(distance), color = WarningInk, fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun RoundButton(label: String, colors: Palette, onClick: () -> Unit, icon: DrawScope.() -> Unit) {
    Box(
        modifier = Modifier
            .size(50.dp)
            .glass(colors, 25.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(26.dp)) { icon() }
    }
}

/** Korlátozás nélkül eddig a sebességig (km/h) telik meg a sebességmérő íve. */
private const val GAUGE_SPEED = 90f

/** Az alsó sáv fölött, jobb oldalon: korlátozás és sebesség. Az ív a megengedettnél telik meg; gyorshajtáskor piros. */
@Composable
private fun SpeedRow(telemetry: Telemetry, colors: Palette, modifier: Modifier) {
    val limit = telemetry.speedLimitKmh.roundToInt()
    val speed = abs(telemetry.speedKmh).roundToInt()
    val tooFast = isSpeeding(telemetry)
    Row(modifier, verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (limit > 0) {
            Box(
                modifier = Modifier
                    .size(50.dp)
                    .background(Color.White, CircleShape)
                    .border(5.5.dp, Color(0xFFD92D27), CircleShape)
                    .semantics { contentDescription = "Korlátozás: $limit" },
                contentAlignment = Alignment.Center,
            ) {
                Text("$limit", color = Color(0xFF111A2E), fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold)
            }
        }
        Box(
            modifier = Modifier
                .size(78.dp)
                .then(if (tooFast) Modifier.panel(AlarmRed, AlarmRed, Color(0x66FFFFFF), 39.dp) else Modifier.glass(colors, 39.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(64.dp)) {
                val line = 4.5.dp.toPx()
                val corner = Offset(line / 2, line / 2)
                val ring = Size(size.width - line, size.height - line)
                val share = (abs(telemetry.speedKmh).toFloat() / (if (limit > 0) limit.toFloat() else GAUGE_SPEED)).coerceIn(0f, 1f)
                val stroke = Stroke(line, cap = StrokeCap.Round)
                drawArc(if (tooFast) Color(0x66FFFFFF) else colors.gaugeTrack, 135f, 270f, false, corner, ring, style = stroke)
                if (share > 0.01f) {
                    val fill = if (tooFast) listOf(Color.White, Color.White) else listOf(Color(0xFF45C8F5), Color(0xFF1784FF))
                    drawArc(Brush.verticalGradient(fill), 135f, 270f * share, false, corner, ring, style = stroke)
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "$speed",
                    color = if (tooFast) Color.White else colors.ink,
                    fontSize = 25.sp,
                    lineHeight = 27.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text("km/h", color = if (tooFast) Color.White else colors.sub, fontSize = 11.sp, lineHeight = 13.sp)
            }
        }
    }
}
