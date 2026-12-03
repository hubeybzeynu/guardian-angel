package com.filelink.app

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal fun errText(e: Throwable): String = if (e is ApiException) (e.message ?: "Something went wrong") else "No connection."

// ───────────────────────── API helpers ─────────────────────────

/** Runs one command on a PC and streams its output lines to [onLine]. Returns the final status. */
suspend fun Api.exec(s: RoomSession, target: String, command: String, onLine: (String) -> Unit): String {
    val start = call("rpcExec", mapOf("target" to target, "method" to "exec", "params" to mapOf("command" to command)), session = s)
    val id = start.getString("callId")
    var seen = 0
    var status = "pending"
    val deadline = System.currentTimeMillis() + 120_000
    while ((status == "pending" || status == "running") && System.currentTimeMillis() < deadline) {
        delay(450)
        val st = call("rpcStatus", mapOf("callId" to id), session = s)
        status = st.optString("status", "done")
        val chunks = st.optJSONArray("chunks") ?: JSONArray()
        for (i in seen until chunks.length()) onLine(chunks.optString(i))
        seen = chunks.length()
        val err = st.optString("error")
        if (err.isNotBlank() && err != "null") onLine("error: $err")
    }
    return status
}

suspend fun Api.auditEvents(s: RoomSession): Pair<List<JSONObject>, String?> {
    val j = call("auditList", session = s)
    val a = j.optJSONArray("events") ?: JSONArray()
    return (0 until a.length()).map { a.getJSONObject(it) } to j.optString("upsell").ifBlank { null }
}

suspend fun Api.pcPicture(s: RoomSession, target: String, camera: Boolean): android.graphics.Bitmap {
    val r = rpc(s, target, "screenshot", if (camera) mapOf("source" to "camera") else mapOf("preview" to true))
    val err = r.optString("error")
    if (err.isNotBlank()) throw ApiException(err, 500)
    val img = r.optString("image").ifBlank { r.optString("data") }.substringAfter("base64,")
    if (img.isBlank()) throw ApiException("The PC sent no picture", 500)
    val bytes = Base64.decode(img, Base64.DEFAULT)
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw ApiException("The picture could not be read", 500)
}

private fun cmdQuote(s: String) = s.replace("\"", "")

// ───────────────────────── Terminal ─────────────────────────

@Composable
fun TerminalSection(session: RoomSession, target: DeviceRow, user: User) {
    val rank = tierRank(user.tierLabel)
    var admin by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val lines = remember { mutableStateListOf("Commands run on ${target.name}. The PC owner must have started FileLink with --shell.") }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var shell by remember { mutableStateOf("cmd") }
    val list = rememberLazyListState()
    fun run(cmd: String) {
        if (cmd.isBlank() || busy) return
        val esc = cmd.replace("\"", "\\\"")
        val full = if (!admin) cmd else when (shell) {
            "powershell" -> "powershell -NoProfile -Command \"$esc\""
            "node" -> "node -e \"$esc\""
            "python" -> "python -c \"$esc\""
            else -> cmd
        }
        lines.add("> $cmd")
        busy = true
        scope.launch {
            try {
                Api.exec(session, target.id, full) { l -> l.split("\n").forEach { lines.add(it.trimEnd()) } }
            } catch (e: Exception) {
                lines.add("error: ${errText(e)}")
            }
            busy = false
        }
    }
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) list.animateScrollToItem(lines.size - 1) }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Admin mode", style = MaterialTheme.typography.labelLarge)
            Switch(checked = admin, enabled = rank >= 1, onCheckedChange = { admin = it; if (!it) shell = "cmd" })
            if (rank < 1) Text("Pro", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { lines.clear() }) { Text("Clear") }
        }
        if (admin) Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("cmd" to "CMD", "powershell" to "PowerShell", "node" to "Node.js", "python" to "Python").forEach { (k, l) ->
                FilterChip(shell == k, { shell = k }, enabled = k == "cmd" || rank >= 2, label = { Text(if (k != "cmd" && rank < 2) "$l · Extended" else l) })
            }
        }
        Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("dir", "whoami", "ipconfig", "tasklist", "hostname", "systeminfo").forEach { c ->
                AssistChip(onClick = { run(c) }, label = { Text(c) })
            }
        }
        Surface(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            LazyColumn(state = list, contentPadding = PaddingValues(12.dp)) {
                items(lines) { l ->
                    Text(l, fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                        color = if (l.startsWith(">")) MaterialTheme.colorScheme.primary else if (l.startsWith("error")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, { input = it }, singleLine = true, modifier = Modifier.weight(1f), placeholder = { Text("Type a command") }, shape = RoundedCornerShape(16.dp))
            Spacer(Modifier.width(8.dp))
            FilledIconButton(onClick = { run(input.trim()); input = "" }, enabled = !busy && input.isNotBlank()) { Icon(Icons.Filled.PlayArrow, "Run") }
        }
    }
}

// ───────────────────────── Open file / link ─────────────────────────

@Composable
fun OpenLinkSection(session: RoomSession, target: DeviceRow) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var path by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun open(what: String, label: String) {
        scope.launch {
            busy = true
            note = try {
                Api.exec(session, target.id, "start \"\" \"${cmdQuote(what)}\"") { }
                "$label opened on ${target.name}"
            } catch (e: Exception) { errText(e) }
            busy = false
        }
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Open a web address in the PC's browser", fontWeight = FontWeight.SemiBold)
        OutlinedTextField(url, { url = it.trim() }, singleLine = true, label = { Text("https://…") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
        Button(
            onClick = { open(if (url.startsWith("http")) url else "https://$url", "Link") },
            enabled = !busy && url.length > 3, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(25.dp),
        ) { Icon(Icons.Filled.Link, null); Spacer(Modifier.width(8.dp)); Text("Open link") }
        Spacer(Modifier.height(8.dp))
        Text("Open a file, folder or program on the PC", fontWeight = FontWeight.SemiBold)
        OutlinedTextField(path, { path = it }, singleLine = true, label = { Text("C:\\Users\\Me\\Documents\\report.pdf") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
        Button(onClick = { open(path.trim(), "File") }, enabled = !busy && path.isNotBlank(), modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(25.dp)) {
            Icon(Icons.Filled.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Open on PC")
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        note?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }
}

// ───────────────────────── PC info ─────────────────────────

private fun flatten(o: JSONObject, prefix: String = "", out: MutableList<Pair<String, String>> = mutableListOf()): List<Pair<String, String>> {
    val it = o.keys()
    while (it.hasNext()) {
        val k = it.next()
        val v = o.opt(k)
        val name = (if (prefix.isEmpty()) k else "$prefix · $k").replace(Regex("([a-z])([A-Z])"), "$1 $2").replaceFirstChar { c -> c.uppercase() }
        when (v) {
            is JSONObject -> flatten(v, name, out)
            is JSONArray -> if (v.length() > 0 && v.length() <= 8 && (0 until v.length()).all { i -> v.opt(i) !is JSONObject && v.opt(i) !is JSONArray })
                out.add(name to (0 until v.length()).joinToString(", ") { i -> v.optString(i) })
            null, JSONObject.NULL -> {}
            else -> if (v.toString().isNotBlank() && v.toString().length < 200) out.add(name to v.toString())
        }
    }
    return out
}

@Composable
fun PcInfoSection(session: RoomSession, target: DeviceRow) {
    var rows by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(target.id, tick) {
        rows = null; err = null
        try { rows = flatten(Api.rpc(session, target.id, "sysinfo")) } catch (e: Exception) { err = errText(e) }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("About ${target.name}", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton(onClick = { tick++ }) { Icon(Icons.Filled.Refresh, "Refresh") }
        }
        if (rows == null && err == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        err?.let { Text(it, Modifier.padding(20.dp), color = MaterialTheme.colorScheme.error) }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(rows ?: emptyList()) { (k, v) ->
                ListItem(
                    headlineContent = { Text(v) }, overlineContent = { Text(k) },
                    colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                )
            }
        }
    }
}

// ───────────────────────── Processes ─────────────────────────

@Composable
fun ProcessesSection(session: RoomSession, target: DeviceRow) {
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<AppWindow>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf<String?>(null) }
    var end by remember { mutableStateOf<AppWindow?>(null) }
    fun load() { scope.launch { loading = true; try { apps = Api.typeTargets(session, target.id) } catch (e: Exception) { note = errText(e) }; loading = false } }
    LaunchedEffect(target.id) { load() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Running apps on ${target.name}", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton(onClick = { load() }) { Icon(Icons.Filled.Refresh, "Refresh") }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        note?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.primary) }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(apps) { a ->
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(a.label, fontWeight = FontWeight.Medium)
                            Text(a.title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        TextButton(onClick = { end = a }) { Text("End", color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
        }
    }
    end?.let { a ->
        AlertDialog(
            onDismissRequest = { end = null },
            title = { Text("End ${a.label}?") },
            text = { Text("Unsaved work in it on ${target.name} will be lost.") },
            confirmButton = {
                TextButton(onClick = {
                    end = null
                    scope.launch {
                        note = try { Api.exec(session, target.id, "taskkill /pid ${a.pid} /f") { }; load(); "${a.label} ended" } catch (e: Exception) { errText(e) }
                    }
                }) { Text("End app") }
            },
            dismissButton = { TextButton(onClick = { end = null }) { Text("Cancel") } },
        )
    }
}

// ───────────────────────── Display (screen + camera) ─────────────────────────

@Composable
fun DisplaySection(session: RoomSession, target: DeviceRow) {
    val scope = rememberCoroutineScope()
    var camera by remember { mutableStateOf(false) }
    var pic by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    fun snap() { scope.launch { busy = true; err = null; try { pic = Api.pcPicture(session, target.id, camera) } catch (e: Exception) { err = errText(e) }; busy = false } }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!camera, { camera = false }, label = { Text("Screen") }, leadingIcon = { Icon(Icons.Filled.DesktopWindows, null, Modifier.size(18.dp)) })
            FilterChip(camera, { camera = true }, label = { Text("Camera") }, leadingIcon = { Icon(Icons.Filled.PhotoCamera, null, Modifier.size(18.dp)) })
        }
        Button(onClick = { snap() }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(25.dp)) {
            Icon(Icons.Filled.CameraAlt, null); Spacer(Modifier.width(8.dp)); Text(if (camera) "Take a camera picture" else "Capture the screen")
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        pic?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)), contentScale = ContentScale.FillWidth) }
        Text("The PC shows a small notice when its screen or camera is captured.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ───────────────────────── Agent ─────────────────────────

@Composable
fun AgentSection(session: RoomSession, target: DeviceRow) {
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun send(cmd: String, ok: String) {
        scope.launch { busy = true; note = try { Api.control(session, target.id, cmd); ok } catch (e: Exception) { errText(e) }; busy = false }
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("FileLink on ${target.name}" + if (target.version.isNotBlank()) " · v${target.version}" else "", color = MaterialTheme.colorScheme.onSurfaceVariant)
        FilledTonalButton(onClick = { send("updateAgent", "Update requested. It restarts when it is done.") }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(18.dp)) {
            Icon(Icons.Filled.SystemUpdate, null); Spacer(Modifier.width(12.dp)); Text("Update FileLink", Modifier.weight(1f))
        }
        FilledTonalButton(onClick = { send("restartAgent", "Restarting FileLink on ${target.name}") }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(18.dp)) {
            Icon(Icons.Filled.Refresh, null); Spacer(Modifier.width(12.dp)); Text("Restart FileLink", Modifier.weight(1f))
        }
        FilledTonalButton(
            onClick = { confirm = Triple("removeAgent", "Stop and remove FileLink?", "It stops running on ${target.name} and is removed from the room. Install it again to reconnect.") },
            enabled = !busy, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer),
        ) { Icon(Icons.Filled.DeleteForever, null); Spacer(Modifier.width(12.dp)); Text("Stop and remove FileLink", Modifier.weight(1f)) }
        OutlinedButton(onClick = { send("flushDns", "DNS cache cleared") }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(18.dp)) {
            Icon(Icons.Filled.Dns, null); Spacer(Modifier.width(12.dp)); Text("Clear DNS cache", Modifier.weight(1f))
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        note?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }
    confirm?.let { (cmd, title, body) ->
        AlertDialog(
            onDismissRequest = { confirm = null }, title = { Text(title) }, text = { Text(body) },
            confirmButton = { TextButton(onClick = { confirm = null; send(cmd, "Done") }) { Text("Continue") } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

// ───────────────────────── Audit ─────────────────────────

@Composable
fun AuditSection(session: RoomSession) {
    var events by remember { mutableStateOf<List<JSONObject>?>(null) }
    var upsell by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(tick) {
        events = null; err = null
        try { val (e, u) = Api.auditEvents(session); events = e; upsell = u } catch (e: Exception) { err = errText(e) }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("What was done in this room", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton(onClick = { tick++ }) { Icon(Icons.Filled.Refresh, "Refresh") }
        }
        if (events == null && err == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        err?.let { Text(it, Modifier.padding(20.dp), color = MaterialTheme.colorScheme.error) }
        upsell?.let { Text(it, Modifier.padding(20.dp), color = MaterialTheme.colorScheme.primary) }
        if (events?.isEmpty() == true && upsell == null) Text("Nothing recorded yet.", Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 24.dp)) {
            items(events ?: emptyList()) { e ->
                val ok = e.optString("status").equals("SUCCESS", true)
                ListItem(
                    headlineContent = { Text(e.optString("details"), maxLines = 3) },
                    supportingContent = { Text("${e.optString("device_name")} · ${e.optString("category")} · ${e.optString("created_at").take(16).replace('T', ' ')}") },
                    leadingContent = { Icon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.Error, null, tint = if (ok) androidx.compose.ui.graphics.Color(0xFF34C759) else MaterialTheme.colorScheme.error) },
                    colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                )
            }
        }
    }
}
