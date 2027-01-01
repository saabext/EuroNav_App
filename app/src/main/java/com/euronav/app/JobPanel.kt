package com.euronav.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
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
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = Modifier.fillMaxWidth().height(58.dp).shadow(6.dp, shape).background(colors.card, shape)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val hasJob = connected && telemetry.destinationCity.isNotBlank()
        val hasRoute = connected && telemetry.routeMeters > 0
        Cell("Rakomány", if (hasJob) telemetry.cargo.ifBlank { "–" } else "Nincs fuvar", colors, Modifier.weight(1f))
        Cell("Hátravan", if (hasRoute) "${(telemetry.routeMeters / 1000).roundToInt()} km" else "–", colors)
        val rest = telemetry.restMinutes
        Cell(
            "Vezetési idő",
            if (connected) shortDuration(rest.roundToInt()) else "–",
            colors,
            alert = connected && rest <= REST_NOTICE_MINUTES,
        )
        val fuel = fuelPercent(telemetry).takeIf { connected }
        Cell("Üzemanyag", if (fuel != null) "$fuel%" else "–", colors, alert = fuel != null && isFuelLow(telemetry))
    }
}

@Composable
private fun Cell(label: String, value: String, colors: Palette, modifier: Modifier = Modifier, alert: Boolean = false) {
    Column(modifier) {
        Text(label, color = colors.sub, fontSize = 11.sp, maxLines = 1)
        Text(
            value,
            color = if (alert) Color(0xFFD97A00) else colors.ink,
            fontSize = 17.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
    add("Vezetési idő" to formatDuration(t.restMinutes.roundToInt()))
    if (t.fuelCapacity > 0) {
        add("Üzemanyag" to "${t.fuelLiters.roundToInt()} / ${t.fuelCapacity.roundToInt()} l")
        if (t.fuelRangeKm > 0) add("Hatótáv" to "${t.fuelRangeKm.roundToInt()} km")
    }
    if (restDistance != null) add("Következő pihenő" to "${(restDistance * MAP_SCALE / 1000).roundToInt()} km")
}

/** A fuvar részletei; koppintásra bezárul. */
@Composable
fun JobPanel(telemetry: Telemetry, restDistance: Double?, colors: Palette, onClose: () -> Unit, modifier: Modifier) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier = modifier
            .widthIn(max = 320.dp)
            .shadow(10.dp, shape)
            .background(colors.card, shape)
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
