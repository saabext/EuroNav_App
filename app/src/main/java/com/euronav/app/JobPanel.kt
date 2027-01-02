package com.euronav.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlin.math.roundToInt

/** Keskeny alsó sáv: rakomány, hátralévő távolság, vezetési idő, üzemanyag. */
@Composable
fun BottomBar(telemetry: Telemetry, connected: Boolean, colors: Palette) {
    Row(
        modifier = Modifier.fillMaxWidth().height(68.dp).glass(colors, 18.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val hasJob = connected && telemetry.destinationCity.isNotBlank()
        val hasRoute = connected && telemetry.routeMeters > 0
        val cargo = if (hasJob) telemetry.cargo.ifBlank { "–" } else "Nincs fuvar"
        Cell("RAKOMÁNY", cargo, colors, Modifier.weight(1f), symbol = if (hasJob) cargoSymbol(telemetry.cargo) else null)
        Divider(colors)
        Cell("HÁTRA VAN", if (hasRoute) "${(telemetry.routeMeters / 1000).roundToInt()} km" else "–", colors)
        Divider(colors)
        val rest = telemetry.restMinutes
        Cell(
            "VEZETÉSI IDŐ",
            if (connected && telemetry.restCounted) formatDuration(maxOf(rest.roundToInt(), 0)) else "–",
            colors,
            alert = connected && telemetry.restCounted && rest <= REST_NOTICE_MINUTES,
        )
        Divider(colors)
        val fuel = fuelPercent(telemetry).takeIf { connected }
        Cell("TANK", if (fuel != null) "$fuel%" else "–", colors, alert = fuel != null && isFuelLow(telemetry))
    }
}

@Composable
private fun Divider(colors: Palette) {
    Box(Modifier.padding(horizontal = 9.dp).size(width = 1.dp, height = 36.dp).background(colors.divider))
}

@Composable
private fun Cell(
    label: String,
    value: String,
    colors: Palette,
    modifier: Modifier = Modifier,
    alert: Boolean = false,
    symbol: String? = null,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = colors.sub, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1, softWrap = false)
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (symbol != null) Text("$symbol ", fontSize = 14.sp, lineHeight = 21.sp, maxLines = 1, softWrap = false)
            Text(
                value,
                color = if (alert) colors.alert else colors.ink,
                fontSize = 17.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

fun formatMoney(amount: Long): String = "%,d €".format(Locale.ROOT, amount).replace(',', ' ')

/** A fuvar adatai soronként: megnevezés és érték. */
fun jobDetails(t: Telemetry, restDistance: Double?): List<Pair<String, String>> = buildList {
    fun place(company: String, city: String) = listOf(company, city).filter { it.isNotBlank() }.joinToString(" · ")
    if (t.destinationCity.isNotBlank()) {
        add("Rakomány" to t.cargo.ifBlank { "–" })
        if (t.cargoTonnes > 0) add("Tömeg" to "%.1f t".format(Locale.ROOT, t.cargoTonnes).replace('.', ',').replace(",0 t", " t"))
        add("Felvétel" to place(t.sourceCompany, t.sourceCity).ifBlank { "–" })
        add("Lerakodás" to place(t.destinationCompany, t.destinationCity))
        if (t.income > 0) add("Díjazás" to formatMoney(t.income))
        if (t.deliveryMinutes > 0) add("Határidőig" to formatDuration(t.deliveryMinutes.roundToInt()))
        add("Rakomány sérülése" to "${(t.cargoDamage * 100).roundToInt()}%")
    }
    if (t.routeMeters > 0) {
        add("Hátralévő út" to "${(t.routeMeters / 1000).roundToInt()} km")
        add("Menetidő" to formatDuration((t.routeSeconds / 60).roundToInt()))
        add("Érkezés" to arrivalTime(t.gameTime, t.routeSeconds))
    }
    add("Vezetési idő" to if (t.restCounted) formatDuration(t.restMinutes.roundToInt()) else "a játék nem számolja")
    if (t.fuelCapacity > 0) {
        add("Üzemanyag" to "${t.fuelLiters.roundToInt()} / ${t.fuelCapacity.roundToInt()} l")
        if (t.fuelRangeKm > 0) add("Hatótáv" to "${t.fuelRangeKm.roundToInt()} km")
    }
    if (restDistance != null) add("Következő pihenő" to "${(restDistance * MAP_SCALE / 1000).roundToInt()} km")
}

/** A fuvar részletei; koppintásra bezárul. */
@Composable
fun JobPanel(telemetry: Telemetry, restDistance: Double?, colors: Palette, onClose: () -> Unit, modifier: Modifier) {
    Column(
        modifier = modifier
            .widthIn(max = 320.dp)
            .glass(colors, 18.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClickLabel = "Bezárás", onClick = onClose)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            if (telemetry.destinationCity.isBlank()) "Nincs aktív fuvar" else "Fuvar adatai",
            color = colors.ink,
            fontSize = 20.sp,
            fontWeight = FontWeight.ExtraBold,
        )
        for ((label, value) in jobDetails(telemetry, restDistance)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(label, color = colors.sub, fontSize = 14.sp)
                Text(
                    value,
                    modifier = Modifier.weight(1f),
                    color = colors.ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}
