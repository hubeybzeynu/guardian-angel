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
data class PowerSched(val id: String, val deviceId: String, val deviceName: String, val action: String, val fireAtMs: Long, val mayStop: Boolean = true)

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
        PowerSched(o.getString("id"), o.optString("device_id"), o.optString("device_name"), o.optString("action"), parseIsoMs(o.optString("fire_at")), o.optBoolean("mayStop", true))
    }
}

suspend fun cancelPowerSchedule(s: RoomSession, p: PowerSched) {
    Api.call("cancelSchedule", mapOf("scheduleId" to p.id), session = s)
    runCatching { Api.control(s, p.deviceId, "cancelShutdown") }
}

fun clock(ms: Long, is24: Boolean = true): String = SimpleDateFormat(if (is24) "HH:mm" else "h:mm a", Locale.getDefault()).format(Date(ms))
fun countdown(ms: Long): String {
    val t = (ms / 1000).coerceAtLeast(0)
    val h = t / 3600; val m = (t % 3600) / 60; val sec = t % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
/** "in 2 h 5 min" for the time picker. */
fun remainingText(ms: Long): String {
    val mins = (ms / 60_000).coerceAtLeast(0)
    val h = mins / 60; val m = mins % 60
    return when { h > 0 && m > 0 -> "in $h h $m min"; h > 0 -> "in $h h"; m > 0 -> "in $m min"; else -> "in under a minute" }
}

/** One shut down or restart, possibly for several devices at the same minute. */
data class PowerGroup(val action: String, val fireAtMs: Long, val items: List<PowerSched>) {
    val count get() = items.size
    val mayStop get() = items.any { it.mayStop }
    val names get() = items.joinToString { it.deviceName }
    val verb get() = if (action == "restart") "Restart" else "Shut down"
    val ing get() = if (action == "restart") "Restarting" else "Shutting down"
    val label get() = if (count > 1) "$count devices" else items.first().deviceName
}
fun groupScheds(l: List<PowerSched>): List<PowerGroup> =
    l.groupBy { it.action to it.fireAtMs / 60_000 }.map { (_, v) -> PowerGroup(v.first().action, v.minOf { it.fireAtMs }, v) }.sortedBy { it.fireAtMs }

object PowerUi { var job by mutableStateOf<PowerJob?>(null) }

private fun use24(): Boolean = Api.store?.getString("clock24") != "0"

/** Schedule a shut down or restart at a clock time (today, or tomorrow if that time has passed). */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun SchedulePowerCard(session: RoomSession, target: DeviceRow, team: List<DeviceRow>, onNote: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<PowerSched>>(emptyList()) }
    var pickAction by remember { mutableStateOf<String?>(null) }
    var is24 by remember { mutableStateOf(use24()) }
    var phase by remember { mutableStateOf<String?>(null) }          // null, "loading", "done"
    var made by remember { mutableStateOf<PowerGroup?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    suspend fun refresh() { runCatching { list = listPowerSchedules(session) } }
    LaunchedEffect(Unit) { while (true) { refresh(); delay(5000) } }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }

    Card(shape = RoundedCornerShape(8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Schedule, null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(10.dp))
                Text("Schedule", fontWeight = FontWeight.SemiBold)
            }
            Text("Pick a time. The PC shuts down or restarts by itself at that time, and you can cancel before then.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { pickAction = "shutdown" }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp)) { Text("Shut down at…") }
                FilledTonalButton(onClick = { pickAction = "restart" }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(8.dp)) { Text("Restart at…") }
            }
            groupScheds(list.filter { it.fireAtMs > now - 60_000 }).forEach { g ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${g.verb} ${if (g.count > 1) "${g.count} devices" else g.items.first().deviceName}", fontWeight = FontWeight.Medium)
                        Text("at ${clock(g.fireAtMs, is24)} · in ${countdown(g.fireAtMs - now)}" + if (g.count > 1) " · ${g.names}" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (g.mayStop) TextButton(onClick = { scope.launch { g.items.forEach { runCatching { cancelPowerSchedule(session, it) } }; refresh(); onNote("Schedule cancelled") } }) { Text("Cancel") }
                }
            }
        }
    }

    pickAction?.let { action ->
        val c = remember { Calendar.getInstance().apply { add(Calendar.MINUTE, 30) } }
        var hh by remember { mutableStateOf(c.get(Calendar.HOUR_OF_DAY)) }
        var mm by remember { mutableStateOf(c.get(Calendar.MINUTE)) }
        key(is24) {
            val st = rememberTimePickerState(hh, mm, is24Hour = is24)
            hh = st.hour; mm = st.minute
            val fire = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, st.hour); set(Calendar.MINUTE, st.minute); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis() + 5_000) add(Calendar.DAY_OF_YEAR, 1)
            }.timeInMillis
            AlertDialog(
                onDismissRequest = { pickAction = null },
                title = { Text("${if (action == "restart") "Restart" else "Shut down"} ${if (team.size > 1) "${team.size} PCs" else target.name} at") },
                text = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(!is24, { is24 = false; Api.store?.putString("clock24", "0") }, label = { Text("12 hour") })
                            FilterChip(is24, { is24 = true; Api.store?.putString("clock24", "1") }, label = { Text("24 hour") })
                        }
                        Spacer(Modifier.height(8.dp))
                        TimePicker(state = st)
                        Text("${clock(fire, is24)} · ${remainingText(fire - now)}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        pickAction = null
                        phase = "loading"; failed = null
                        scope.launch {
                            try {
                                val secs = ((fire - System.currentTimeMillis()) / 1000).coerceAtLeast(1)
                                val made1 = mutableListOf<PowerSched>()
                                val bad = mutableListOf<String>()
                                team.forEach { d ->
                                    try {
                                        Api.control(session, d.id, action, mapOf("seconds" to secs))
                                        Api.call("schedulePower", mapOf("target" to d.id, "powerAction" to action, "fireAt" to isoUtc(fire)), session = session)
                                    } catch (e: Exception) { bad.add("${d.name}: ${if (e is ApiException) e.message ?: "failed" else "no connection"}") }
                                }
                                if (bad.size == team.size) throw ApiException(bad.joinToString("\n"), 503)
                                refresh()
                                made = PowerGroup(action, fire, list.filter { s -> team.any { it.id == s.deviceId } && kotlin.math.abs(s.fireAtMs - fire) < 60_000 && s.action == action }.ifEmpty { team.map { PowerSched("", it.id, it.name, action, fire) } })
                                phase = "done"
                            } catch (e: Exception) {
                                failed = if (e is ApiException) e.message ?: "Could not schedule" else "No connection."
                                phase = "done"
                            }
                        }
                    }) { Text("Schedule") }
                },
                dismissButton = { TextButton(onClick = { pickAction = null }) { Text("Cancel") } },
            )
        }
    }

    if (phase == "loading") BusyDialog("Setting the time on ${if (team.size > 1) "${team.size} devices" else target.name}") { phase = null }
    if (phase == "done") {
        val g = made
        AlertDialog(
            onDismissRequest = { phase = null },
            icon = { Icon(if (failed == null) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline, null, tint = if (failed == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) },
            title = { Text(if (failed == null) "Scheduled" else "Could not schedule") },
            text = {
                if (failed != null) Text(failed!!)
                else if (g != null) Text("${g.verb} ${if (g.count > 1) "${g.count} devices" else g.items.first().deviceName} at ${clock(g.fireAtMs, is24)} (${remainingText(g.fireAtMs - System.currentTimeMillis())}).\n${if (g.count > 1) g.names else "You can cancel until then."}")
            },
            confirmButton = { TextButton(onClick = { phase = null }) { Text("Done") } },
            dismissButton = {
                if (failed == null && g != null) TextButton(onClick = {
                    phase = null
                    scope.launch {
                        refresh()
                        list.filter { s -> g.items.any { it.deviceId == s.deviceId } && s.action == g.action && kotlin.math.abs(s.fireAtMs - g.fireAtMs) < 60_000 }.forEach { runCatching { cancelPowerSchedule(session, it) } }
                        refresh(); onNote("Schedule cancelled")
                    }
                }) { Text("Cancel schedule") }
            },
        )
    }
}

/**
 * Lives at the top of the room screen, so it shows whatever section is open: PCs that are shut down now, one by one or all at once, and
 * a planned one 5 minutes, 2 minutes and 30 seconds before its time.
 */
@Composable
fun PowerWatch(session: RoomSession) {
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<PowerSched>>(emptyList()) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var closed by remember { mutableStateOf(mapOf<Long, Int>()) } // minute of the plan to the warning that was closed
    LaunchedEffect(session.code) { while (true) { runCatching { list = listPowerSchedules(session) }; delay(10_000) } }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(500) } }
    PowerUi.job?.let { j -> key(j) { PowerJobNotice(j) { PowerUi.job = null } }; return }
    val g = groupScheds(list).filter { val s = warnStep((it.fireAtMs - now + 999) / 1000); s >= 0 && now - it.fireAtMs < 60_000 && (closed[it.fireAtMs / 60_000] ?: -1) < s }.minByOrNull { it.fireAtMs } ?: return
    key(g.action, g.fireAtMs / 60_000) {
        PowerPlanNotice(g, now, onStop = { list = list.filter { s -> g.items.none { it.id == s.id } }; scope.launch { g.items.forEach { runCatching { cancelPowerSchedule(session, it) } } } }, onHide = { closed = closed + (g.fireAtMs / 60_000 to warnStep((g.fireAtMs - now + 999) / 1000)) })
    }
}
