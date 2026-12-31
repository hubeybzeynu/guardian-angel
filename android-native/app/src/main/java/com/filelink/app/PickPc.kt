package com.filelink.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Nothing but the choice of a PC, for a section that is of no use without one. A PC that is on opens with one tap. One that is off can be
 * tapped too: the page waits, and opens it by itself as soon as it is on. Same as the website's PickPc.
 */
@Composable
internal fun PickPc(devices: List<DeviceRow>, onMore: () -> Unit, onPick: (DeviceRow) -> Unit) {
    val pcs = devices.filter { it.kind != "web" && it.accepted }
        .sortedWith(compareByDescending<DeviceRow> { it.online }.thenByDescending { if (it.online) "" else it.seen }.thenBy { it.name.lowercase() })
    val on = pcs.count { it.online }
    var waiting by remember { mutableStateOf("") }
    LaunchedEffect(devices, waiting) { if (waiting.isNotEmpty()) pcs.firstOrNull { it.id == waiting && it.online }?.let(onPick) }
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer) {
            Icon(Icons.Filled.Computer, null, Modifier.padding(15.dp).size(28.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.height(14.dp))
        Text(if (pcs.isEmpty()) "No PC in this room yet" else "Select a PC", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
        Spacer(Modifier.height(4.dp))
        Text(
            when {
                pcs.isEmpty() -> "Install FileLink on your PC and join this room there. Then it is listed here."
                on > 0 -> "Its screen opens here, with the mouse and the keyboard."
                waiting.isNotEmpty() -> "Switch it on. It opens here by itself."
                else -> "No PC is on right now. Tap one, and it opens as soon as it is on."
            },
            color = grey, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(18.dp))
        pcs.take(8).forEach { d ->
            val mine = waiting == d.id
            Surface(
                shape = RoundedCornerShape(14.dp), color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).clickable { if (d.online) onPick(d) else waiting = if (mine) "" else d.id },
            ) {
                Row(Modifier.heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Computer, null, Modifier.size(26.dp), tint = if (d.online) MaterialTheme.colorScheme.primary else grey)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(pcTitleOf(d), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (mine) "Waiting for it. Tap to stop" else if (d.online) "On" else offFor(d.seen), style = MaterialTheme.typography.bodyMedium, color = grey, maxLines = 1)
                    }
                    if (mine) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Icon(Icons.Filled.ChevronRight, null, tint = grey)
                }
            }
        }
        if (pcs.size > 8) TextButton(onClick = onMore) { Text("All ${pcs.size} PCs") }
    }
}
