package com.euronav.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val FriendGreen = Color(0xFF1FA35B)

/** A másik játékos sávja alul: merre van, milyen messze, mennyivel megy. Koppintásra a részletek. */
@Composable
fun FriendChip(name: String, friend: Telemetry, me: Telemetry, camera: MapCamera, freeView: FreeView?, colors: Palette, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = Modifier
            .height(56.dp)
            .shadow(6.dp, shape)
            .clip(shape)
            .background(colors.card)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Canvas(Modifier.size(30.dp)) {
            // Rajzolás közben olvassuk a helyzetet, így mozgás közben nem épül újra a képernyő.
            val truck = camera.pose
            val other = camera.friend ?: return@Canvas
            val turn = directionTo(truck, other) - (freeView?.bearing ?: truck.heading)
            drawCircle(FriendGreen)
            rotate(Math.toDegrees(turn).toFloat()) {
                val r = size.minDimension / 2
                val arrow = Path().apply {
                    moveTo(center.x, center.y - r * 0.68f)
                    lineTo(center.x + r * 0.5f, center.y + r * 0.5f)
                    lineTo(center.x, center.y + r * 0.22f)
                    lineTo(center.x - r * 0.5f, center.y + r * 0.5f)
                    close()
                }
                drawPath(arrow, Color.White)
            }
        }
        Column(Modifier.widthIn(max = 130.dp)) {
            Text(name, color = colors.ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${friendDistance(me, friend)} · ${friendSpeed(friend)}",
                color = colors.sub, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun FriendDialog(
    name: String,
    friend: Telemetry,
    me: Telemetry,
    cities: List<City>,
    following: Boolean,
    onFollow: () -> Unit,
    onShow: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                placeName(cities, friend.x, friend.z)?.let { Text(it, fontWeight = FontWeight.Bold) }
                Text("${friendDistance(me, friend)} légvonalban · ${friendSpeed(friend)}")
                Text(friendJob(friend))
                TextButton(onClick = onFollow) { Text(if (following) "Ne vezess hozzá" else "Vezess hozzá") }
                TextButton(onClick = onShow) { Text("Mutasd a térképen") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Bezárás") } },
    )
}
