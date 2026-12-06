package com.filelink.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** A shut down or restart that is waiting for its time. It lives in the database, so every screen and device sees it. */
data class PowerSched(val id: String, val deviceId: String, val deviceName: String, val action: String, val fireAtMs: Long)

/** "2026-12-06T10:00:00.123456+00:00" or "...Z" to milliseconds. Works on old Android (no java.time). */
fun parseIsoMs(s: String): Long {
    val base = s.take(19)
    val rest = s.drop(19).replace(Regex("^\\.\\d+"), "")
    val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    var ms = f.parse(base)?.time ?: return 0L
    val m = Regex("([+-])(\\d\\d):?(\\d\\d)").find(rest)
    if (m != null) {
        val off = (m.groupValues[2].toLong() * 60 + m.groupValues[3].toLong()) * 60_000
        ms -= if (m.groupValues[1] == "+") off else -off
    }
    return ms
}

fun isoUtc(ms: Long): String =
    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

suspend fun listPowerSchedules(s: RoomSession): List<PowerSched> {
    val a = Api.call("listSchedules", session = s, readTimeoutMs = 15_000).optJSONArray("schedules") ?: return emptyList()
    return (0 until a.length()).map {
        val o = a.getJSONObject(it)
        PowerSched(o.getString("id"), o.optString("device_id"), o.optString("device_name"), o.optString("action"), parseIsoMs(o.optString("fire_at")))
    }
}

suspend fun cancelPowerSchedule(s: RoomSession, p: PowerSched) {
    Api.call("cancelSchedule", mapOf("scheduleId" to p.id), session = s)
    runCatching { Api.control(s, p.deviceId, "cancelShutdown") }
}

fun clock(ms: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
fun countdown(ms: Long): String {
    val t = (ms / 1000).coerceAtLeast(0)
    val h = t / 3600; val m = (t % 3600) / 60; val sec = t % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/** Schedule a shut down or restart at a clock time (today, or tomorrow if that time has passed). */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun SchedulePowerCard(session: RoomSession, target: DeviceRow, team: List<DeviceRow>, onNote: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<PowerSched>>(emptyList()) }
    var pickAction by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    suspend fun refresh() { runCatching { list = listPowerSchedules(session) } }
    LaunchedEffect(Unit) { while (true) { refresh(); delay(5000) } }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }

    Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Schedule, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text("Schedule", fontWeight = FontWeight.SemiBold)
            }
            Text("Pick a time. The PC shuts down or restarts by itself at that time, and you can cancel before then.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { pickAction = "shutdown" }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(16.dp)) { Text("Shut down at…") }
                FilledTonalButton(onClick = { pickAction = "restart" }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(16.dp)) { Text("Restart at…") }
            }
            list.filter { it.fireAtMs > now - 60_000 }.forEach { p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${if (p.action == "restart") "Restart" else "Shut down"} ${p.deviceName}", fontWeight = FontWeight.Medium)
                        Text("at ${clock(p.fireAtMs)} · in ${countdown(p.fireAtMs - now)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { scope.launch { runCatching { cancelPowerSchedule(session, p) }; refresh(); onNote("Schedule cancelled") } }) { Text("Cancel") }
                }
            }
        }
    }

    pickAction?.let { action ->
        val c = Calendar.getInstance().apply { add(Calendar.MINUTE, 30) }
        val st = rememberTimePickerState(c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), is24Hour = true)
        AlertDialog(
            onDismissRequest = { pickAction = null },
            title = { Text("${if (action == "restart") "Restart" else "Shut down"} ${if (team.size > 1) "${team.size} PCs" else target.name} at") },
            text = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TimePicker(state = st) } },
            confirmButton = {
                TextButton(onClick = {
                    pickAction = null
                    val fire = Calendar.getInstance().apply {
                        set(Calendar.HOUR_OF_DAY, st.hour); set(Calendar.MINUTE, st.minute); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                        if (timeInMillis <= System.currentTimeMillis() + 5_000) add(Calendar.DAY_OF_YEAR, 1)
                    }.timeInMillis
                    scope.launch {
                        try {
                            val secs = ((fire - System.currentTimeMillis()) / 1000).coerceAtLeast(1)
                            team.forEach { d ->
                                Api.control(session, d.id, action, mapOf("seconds" to secs))
                                Api.call("schedulePower", mapOf("target" to d.id, "powerAction" to action, "fireAt" to isoUtc(fire)), session = session)
                            }
                            onNote("${if (action == "restart") "Restart" else "Shut down"} set for ${clock(fire)}")
                        } catch (e: Exception) {
                            onNote(if (e is ApiException) e.message ?: "Could not schedule" else "No connection.")
                        }
                        refresh()
                    }
                }) { Text("Schedule") }
            },
            dismissButton = { TextButton(onClick = { pickAction = null }) { Text("Cancel") } },
        )
    }
}

/**
 * Lives at the top of the room screen, so it shows whatever section is open: when a schedule is about to fire (or has just fired)
 * a box counts down, names the device, and can cancel it.
 */
@Composable
fun PowerWatch(session: RoomSession) {
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<PowerSched>>(emptyList()) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var dismissed by remember { mutableStateOf(setOf<String>()) }
    LaunchedEffect(session.code) { while (true) { runCatching { list = listPowerSchedules(session) }; delay(5000) } }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val due = list.filter { it.id !in dismissed && it.fireAtMs - now <= 60_000 && now - it.fireAtMs < 120_000 }.minByOrNull { it.fireAtMs } ?: return
    val left = due.fireAtMs - now
    val what = if (due.action == "restart") "restarting" else "shutting down"
    AlertDialog(
        onDismissRequest = { dismissed = dismissed + due.id },
        icon = { Icon(Icons.Filled.PowerSettingsNew, null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(if (left > 0) "${due.deviceName} is $what in ${countdown(left)}" else "${due.deviceName} is $what now") },
        text = { Text(if (left > 0) "Scheduled for ${clock(due.fireAtMs)}. Cancel to keep it on." else "The command was sent. Cancel if it is still within the grace period.") },
        confirmButton = {
            TextButton(onClick = { scope.launch { runCatching { cancelPowerSchedule(session, due) }; list = list.filter { it.id != due.id } } }) { Text("Cancel it") }
        },
        dismissButton = { TextButton(onClick = { dismissed = dismissed + due.id }) { Text("Hide") } },
    )
}
