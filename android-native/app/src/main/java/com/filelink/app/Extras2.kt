package com.filelink.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

// ───────────────────────── Wake-on-LAN ─────────────────────────

private fun macKey(id: String) = "macs_$id"

/** Wakes a sleeping or switched-off PC. An online PC on the same network sends the wake-up packet. */
@Composable
fun WakeSection(session: RoomSession, store: Store, devices: List<DeviceRow>) {
    val scope = rememberCoroutineScope()
    val pcs = devices.filter { it.kind != "web" && it.platform.contains("win", true) }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0) }
    // Learn the network address of every PC that is online now, so it can be woken later when it is off.
    LaunchedEffect(devices.map { it.id to it.online }) {
        pcs.filter { it.online }.forEach { d ->
            try {
                val macs = Api.control(session, d.id, "networkAddresses").optJSONObject("result")?.optJSONArray("macs")
                if (macs != null && macs.length() > 0) { store.putString(macKey(d.id), macs.toString()); tick++ }
            } catch (_: Exception) { }
        }
    }
    val helper = pcs.firstOrNull { it.online }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("A PC that is on and on the same network as the sleeping one sends the wake-up signal. The PC must have Wake-on-LAN switched on in its BIOS and network card settings.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (helper == null) Text("No PC is online right now to send the signal.", color = MaterialTheme.colorScheme.error)
        key(tick) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(pcs) { d ->
                    val macs = store.getString(macKey(d.id))?.let { runCatching { JSONArray(it) }.getOrNull() }
                    Card(shape = RoundedCornerShape(18.dp)) {
                        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(d.name, fontWeight = FontWeight.SemiBold)
                                Text(if (d.online) "Online" else if (macs == null) "Offline — never seen online here, so its address is unknown" else "Offline", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Button(enabled = !busy && !d.online && macs != null && helper != null, onClick = {
                                busy = true; note = null
                                scope.launch {
                                    var sent = 0
                                    try {
                                        for (i in 0 until (macs?.length() ?: 0)) {
                                            val r = Api.rpc(session, helper!!.id, "control", mapOf("command" to "wake", "mac" to macs!!.getString(i)))
                                            if (r.optJSONObject("result")?.optBoolean("ok") == true || r.optBoolean("ok")) sent++
                                        }
                                        note = if (sent > 0) "Wake-up signal sent for ${d.name} through ${helper!!.name}. It can take up to a minute." else "${helper!!.name} could not send it on its network."
                                    } catch (e: Exception) { note = errText(e) }
                                    busy = false
                                }
                            }) { Icon(Icons.Filled.PowerSettingsNew, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Wake") }
                        }
                    }
                }
            }
        }
        if (busy) LoadingRow()
        note?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }
}

// ───────────────────────── Macros ─────────────────────────

private data class Macro(val name: String, val steps: List<String>)

private fun loadMacros(store: Store): List<Macro> = runCatching {
    val a = JSONArray(store.getString("macros") ?: "[]")
    (0 until a.length()).map { i -> val o = a.getJSONObject(i); Macro(o.getString("name"), o.getJSONArray("steps").let { s -> (0 until s.length()).map { s.getString(it) } }) }
}.getOrDefault(emptyList())

private fun saveMacros(store: Store, list: List<Macro>) {
    store.putString("macros", JSONArray().apply { list.forEach { m -> put(JSONObject().put("name", m.name).put("steps", JSONArray(m.steps))) } }.toString())
}

/** Runs one macro line: "key ctrl+s", "type hello", "open https://…", "run ipconfig" or "wait 1000". */
private suspend fun runMacroStep(session: RoomSession, d: DeviceRow, line: String) {
    val cmd = line.substringBefore(' ').lowercase(); val arg = line.substringAfter(' ', "").trim()
    when (cmd) {
        "key" -> Api.control(session, d.id, "keyboardShortcut", mapOf("keys" to arg))
        "type" -> Api.control(session, d.id, "keyboardType", mapOf("text" to arg, "enter" to false))
        "open" -> Api.exec(session, d.id, "start \"\" \"${arg.replace("\"", "")}\"") { }
        "run" -> Api.exec(session, d.id, arg) { }
        "wait" -> kotlinx.coroutines.delay((arg.toLongOrNull() ?: 500L).coerceIn(0L, 5000L))
        else -> throw ApiException("Unknown step \"$cmd\"", 400)
    }
}

/** Saved one-tap sequences: shortcuts, typing, opening things and commands. */
@Composable
fun MacrosSection(session: RoomSession, store: Store, target: DeviceRow?, team: List<DeviceRow>) {
    if (target == null) { NeedDevice(); return }
    val scope = rememberCoroutineScope()
    var macros by remember { mutableStateOf(loadMacros(store)) }
    var editing by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = { name = ""; text = ""; editing = true }, modifier = Modifier.fillMaxWidth()) { Icon(Icons.Filled.Add, null); Spacer(Modifier.width(8.dp)); Text("New macro") }
        if (macros.isEmpty()) Text("No macros yet. A macro is a list of steps that run one after another on the selected PC.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(macros) { m ->
                Card(shape = RoundedCornerShape(18.dp)) {
                    Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(m.name, fontWeight = FontWeight.SemiBold); Text("${m.steps.size} steps", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        FilledIconButton(enabled = !busy, onClick = {
                            busy = true; note = null
                            scope.launch {
                                try {
                                    team.forEach { d -> m.steps.forEachIndexed { i, s -> try { runMacroStep(session, d, s) } catch (e: Exception) { throw ApiException("${d.name}, step ${i + 1}: ${errText(e)}", 500) } } }
                                    note = "\"${m.name}\" finished on ${if (team.size > 1) "${team.size} PCs" else target.name}"
                                } catch (e: Exception) { note = errText(e) }
                                busy = false
                            }
                        }) { Icon(Icons.Filled.PlayArrow, "Run") }
                        IconButton(onClick = { macros = macros - m; saveMacros(store, macros) }) { Icon(Icons.Filled.Delete, "Delete") }
                    }
                }
            }
        }
        if (busy) LoadingRow()
        note?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }
    if (editing) AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text("New macro") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(text, { text = it }, label = { Text("Steps, one per line") }, minLines = 4,
                    supportingText = { Text("key ctrl+s · type hello · open https://… · run ipconfig · wait 1000") })
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && text.isNotBlank(), onClick = {
                macros = macros + Macro(name.trim(), text.lines().map { it.trim() }.filter { it.isNotEmpty() }); saveMacros(store, macros); editing = false
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } },
    )
}
