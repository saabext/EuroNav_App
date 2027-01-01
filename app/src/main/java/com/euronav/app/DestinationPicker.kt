package com.euronav.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Célválasztó: fajta szerint a legközelebbiek; az indítás pillanatában érvényes helyzettől mérve. */
@Composable
fun DestinationPicker(
    telemetry: Telemetry,
    navigator: Navigator,
    cities: List<City>,
    onPick: (Destination?) -> Unit,
    onDismiss: () -> Unit,
) {
    var kind by remember { mutableStateOf(PlaceKind.SERVICE) }
    var search by remember { mutableStateOf("") }
    val x = remember { telemetry.x }
    val z = remember { telemetry.z }
    val list = remember(kind, search, navigator.places, navigator.signs, cities) {
        choices(kind, navigator.places, navigator.signs, cities, x, z, search)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Hová menjünk?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                navigator.destination?.let { Text("Most: ${it.name}", fontSize = 14.sp) }
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PlaceKind.entries.forEach { option ->
                        FilterChip(
                            selected = kind == option,
                            onClick = { kind = option },
                            label = { Text("${option.symbol} ${option.label}") },
                        )
                    }
                }
                if (kind == PlaceKind.CITY) {
                    OutlinedTextField(search, { search = it }, label = { Text("Város neve") }, singleLine = true)
                }
                if (list.isEmpty()) {
                    Text(
                        when (kind) {
                            PlaceKind.CITY -> "Nincs ilyen város."
                            PlaceKind.REST -> "A pihenők listája még nem töltődött be."
                            else -> "A lista még nem töltődött be (places.bin a Tiles mappában)."
                        },
                    )
                }
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    items(list) { choice ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onPick(choice.destination) }.padding(vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(choice.destination.name, Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text(formatDistance(choice.distance.coerceAtLeast(20.0)), fontSize = 14.sp)
                        }
                    }
                }
                Text("A távolság légvonalban értendő. A térképen hosszan nyomva bármely pont kijelölhető.", fontSize = 12.sp)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Bezárás") } },
        dismissButton = {
            if (navigator.destination != null) TextButton(onClick = { onPick(null) }) { Text("Cél törlése") }
        },
    )
}
