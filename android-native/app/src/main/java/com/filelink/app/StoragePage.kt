package com.filelink.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

private val TONES = listOf(Color(0xFF2383FF), Color(0xFF7DB5FF), Color(0xFF0B57D0), Color(0xFFB9D6FF), Color(0xFF8A94A6), Color(0xFF4B5563))

/** How much space is left, what takes it, and the biggest files (the same numbers as Storage on the website). */
@Composable
fun StoragePage(session: RoomSession, user: User, onClose: () -> Unit) {
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(session.code) { try { data = Api.call("storage", session = session, user = user) } catch (e: Exception) { err = errText(e) } }
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Filled.ArrowBack, "Back") }
            Text("Storage", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            err?.let { Text("The storage could not be read. $it", color = MaterialTheme.colorScheme.error) }
            val d = data
            if (d == null) { if (err == null) LoadingRow(); return@Column }
            val quota = d.optLong("quota").coerceAtLeast(1); val used = d.optLong("used")
            Text("${fmtSize((quota - used).coerceAtLeast(0))} left", fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1.4).sp)
            val n = d.optInt("count")
            Text("All your rooms share ${fmtSize(quota)}, and use ${fmtSize(used)} together. ${session.name} uses ${fmtSize(d.optLong("roomUsed"))}, in $n ${if (n == 1) "file" else "files"}.", color = quiet)
            val kinds = d.optJSONObject("kinds")?.let { k -> k.keys().asSequence().map { it to k.getJSONObject(it) }.sortedByDescending { it.second.optLong("bytes") }.toList() } ?: emptyList()
            Row(Modifier.fillMaxWidth().height(22.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                kinds.forEachIndexed { i, (_, v) ->
                    val part = (v.optLong("bytes").toFloat() / quota).coerceIn(0f, 1f)
                    if (part > 0f) Box(Modifier.weight(part.coerceAtLeast(0.01f)).fillMaxHeight().background(TONES[i % TONES.size]))
                }
                val rest = 1f - kinds.sumOf { (it.second.optLong("bytes").toDouble() / quota) }.toFloat()
                if (rest > 0.001f) Spacer(Modifier.weight(rest))
            }
            kinds.forEachIndexed { i, (k, v) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).clip(RoundedCornerShape(3.dp)).background(TONES[i % TONES.size])); Spacer(Modifier.width(10.dp))
                    Text(k, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    Text("${fmtSize(v.optLong("bytes"))}, ${v.optInt("files")} ${if (v.optInt("files") == 1) "file" else "files"}", color = quiet)
                }
            }
            val big = d.optJSONArray("largest") ?: JSONArray()
            if (big.length() > 0) {
                Spacer(Modifier.height(8.dp))
                Text("The biggest files", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                for (i in 0 until big.length()) {
                    val f = big.getJSONObject(i)
                    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(f.optString("name"), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val from = if (f.isNull("from")) "" else f.optString("from")
                            if (from.isNotBlank()) Text("From $from", style = MaterialTheme.typography.bodySmall, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(12.dp)); Text(fmtSize(f.optLong("size")), fontWeight = FontWeight.SemiBold)
                    }
                }
            } else Text("No files in this room yet.", color = quiet)
        }
    }
}
