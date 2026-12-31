package com.euronav.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Alarm = Color(0xFFB3261E)

/** A felső sáv, amíg nem jön adat a játékból: mi a gond, és mit lehet tenni. */
@Composable
fun ConnectionCard(
    link: Link,
    problem: NetworkProblem?,
    wifi: WifiLink?,
    host: String,
    colors: Palette,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val title: String
    val detail: String
    when {
        link == Link.WAITING_FOR_GAME -> {
            title = "Várom a játékot"
            detail = "A híd elérhető, de a játékból még nem jön adat."
        }
        host.isBlank() -> {
            title = "Nincs beállítva a PC"
            detail = "Indítsd el a Windows-hidat, és add meg a PC címét (⚙)."
        }
        problem == NetworkProblem.NO_WIFI -> {
            title = "Nincs Wi-Fi"
            detail = "Csatlakozz arra a hálózatra, amelyiken a PC van."
        }
        problem == NetworkProblem.WRONG_NETWORK -> {
            title = "Rossz Wi-Fi hálózat"
            detail = "A telefon másik hálózatra került, ott a PC nem érhető el. Válts vissza a PC hálózatára.\n" +
                "Telefon: ${wifi?.address} · PC: $host"
        }
        else -> {
            title = "Újracsatlakozás…"
            detail = "A híd nem válaszol ($host). Fut a PC-n? Ha több Wi-Fi van otthon, nézd meg, jó hálózaton van-e a telefon."
        }
    }
    val network = problem == NetworkProblem.NO_WIFI || problem == NetworkProblem.WRONG_NETWORK
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .shadow(8.dp, shape)
            .clip(shape)
            .background(if (network) Alarm else colors.top)
            .clickable(enabled = problem != null) {
                try {
                    context.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
                } catch (e: ActivityNotFoundException) {
                    // Nincs ilyen beállítóképernyő ezen a készüléken.
                }
            }
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Text(title, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
        Text(detail, color = Color(0xFFF1F3F9), fontSize = 15.sp)
        if (problem != null) {
            Text(
                if (network) "Koppints ide a Wi-Fi beállításokhoz. Utána magától visszacsatlakozik." else "Koppints ide a Wi-Fi beállításokhoz.",
                color = Color(0xFFF1F3F9),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
