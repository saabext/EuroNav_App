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
import androidx.compose.runtime.remember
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
    unitsPerDp: Double,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onSettings: () -> Unit,
    freeView: FreeView?,
    onFreeView: (FreeView?) -> Unit,
    onZoomBy: (Float) -> Unit,
    canFollow: Boolean,
    onFollow: () -> Unit,
) {
    val colors = palette(night)
    val connected = link == Link.LIVE
    Box(Modifier.fillMaxSize()) {
        MapView(telemetry, tiles, details, navigator.graph, navigator.signs, navigator.route, navigator.segment, night, unitsPerDp, freeView, onFreeView, onZoomBy)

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
                    navigator.crossingDistance?.let { CrossingWarning(it) }
                    if (navigator.restNeed != RestNeed.NONE) {
                        RestNotice(telemetry, navigator.restNeed, navigator.route, navigator.restDistance)
                    }
                }
            }

            Column(
                modifier = Modifier.align(Alignment.CenterEnd),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RoundButton("+", "Nagyítás", colors, onZoomIn)
                RoundButton("−", "Kicsinyítés", colors, onZoomOut)
                RoundButton("⚙", "Beállítások", colors, onSettings)
                if (canFollow) {
                    RoundButton("➤", "Vissza a kamionhoz", colors, onFollow)
                }
            }

            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                val limit = telemetry.speedLimitKmh.roundToInt()
                if (connected && limit > 0) {
                    SpeedLimit(limit)
                    Spacer(Modifier.height(10.dp))
                }
                BottomBar(telemetry, connected, navigator.target, navigator.restDistance, colors)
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

@Composable
private fun SpeedLimit(limit: Int) {
    Box(
        modifier = Modifier
            .padding(start = 8.dp)
            .size(56.dp)
            .background(Color.White, CircleShape)
            .border(6.dp, Color(0xFFD92D27), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text("$limit", color = Color(0xFF111A2E), fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
private fun BottomBar(telemetry: Telemetry, connected: Boolean, target: JobTarget?, restDistance: Double?, colors: Palette) {
    val shape = RoundedCornerShape(22.dp)
    val hasRoute = connected && telemetry.routeMeters > 0
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(
            modifier = Modifier.width(92.dp).height(122.dp).shadow(6.dp, shape).background(colors.card, shape),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            val speed = if (connected) telemetry.speedKmh.roundToInt().toString() else "–"
            Text(speed, color = colors.ink, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold)
            Text("km/h", color = colors.sub, fontSize = 13.sp)
        }
        Column(
            modifier = Modifier.weight(1f).height(122.dp).shadow(6.dp, shape).background(colors.card, shape)
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            if (connected && target != null) {
                Text(
                    target.label,
                    color = colors.ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val time = if (hasRoute) formatDuration((telemetry.routeSeconds / 60).roundToInt()) else "Nincs útvonal"
            Text(time, color = colors.eta, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
            if (hasRoute) {
                val km = (telemetry.routeMeters / 1000).roundToInt()
                Text(
                    "$km km · érkezés ${arrivalTime(telemetry.gameTime, telemetry.routeSeconds)}",
                    color = colors.ink,
                    fontSize = 14.sp,
                )
            }
            if (connected) {
                Text(
                    "Vezethetsz még ${formatDuration(telemetry.restMinutes.roundToInt())}" +
                        restDistance?.let { " · P ${mapKilometers(it)} km" }.orEmpty(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = colors.sub,
                    fontSize = 13.sp,
                )
            }
        }
    }
}
