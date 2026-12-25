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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.luminance
import org.json.JSONArray
import org.json.JSONObject

internal fun errText(e: Throwable): String = if (e is ApiException) (e.message ?: "Something went wrong") else "No connection."

// ───────────────────────── API helpers ─────────────────────────

/** Runs one command on a PC and streams its output lines to [onLine]. Returns the final status. */
suspend fun Api.exec(s: RoomSession, target: String, command: String, timeoutMs: Long, onCall: ((String) -> Unit)? = null, onLine: (String) -> Unit): String {
    val start = call("rpcExec", mapOf("target" to target, "method" to "exec", "params" to mapOf("command" to command)), session = s)
    val id = start.getString("callId")
    onCall?.invoke(id)
    val began = System.currentTimeMillis()
    var seen = 0
    var status = "pending"
    val deadline = System.currentTimeMillis() + timeoutMs
    while ((status == "pending" || status == "running") && System.currentTimeMillis() < deadline) {
        delay(if (System.currentTimeMillis() - began > 20_000) 1200L else 450L)
        val st = call("rpcStatus", mapOf("callId" to id), session = s)
        status = st.optString("status", "done")
        val chunks = st.optJSONArray("chunks") ?: JSONArray()
        for (i in seen until chunks.length()) onLine(chunks.optString(i))
        seen = chunks.length()
        val err = if (st.isNull("error")) "" else st.optString("error")
        if (err.isNotBlank() && err != "null") onLine("error: $err")
        if (status != "pending" && status != "running") {
            // Chunks can be lost when many arrive at once: the final result always has the full text.
            val r = st.optJSONObject("result")
            if (r != null) {
                val out = r.optString("stdout"); val er = r.optString("stderr")
                if (chunks.length() == 0) {
                    if (out.isNotEmpty()) onLine(out)
                    if (er.isNotEmpty()) onLine("\u001B[31m$er\u001B[0m")
                }
            }
        }
    }
    return status
}

suspend fun Api.exec(s: RoomSession, target: String, command: String, onLine: (String) -> Unit): String = exec(s, target, command, 120_000L, null, onLine)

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

private fun normPath(base: String, arg: String): String {
    val a = arg.trim().trim('"')
    if (a.isEmpty() || a == ".") return base
    if (Regex("^[a-zA-Z]:[\\\\/].*").matches(a) || a.startsWith("\\\\") || a.startsWith("/")) return a
    if (a == "..") {
        val s = base.trimEnd('/', '\\')
        val k = maxOf(s.lastIndexOf('/'), s.lastIndexOf('\\'))
        return if (k <= 0) (if (base.length >= 2 && base[1] == ':') base.take(3) else "/") else s.substring(0, k).let { if (it.length == 2 && it[1] == ':') "$it\\" else it }
    }
    val sep = if (base.contains('\\')) "\\" else "/"
    return (if (base.endsWith("/") || base.endsWith("\\")) base else base + sep) + a
}

@Composable
fun TerminalSection(
    session0: RoomSession, current: DeviceRow?, user: User,
    devices0: List<DeviceRow> = emptyList(), onTarget: (DeviceRow) -> Unit = {}, store: Store? = null,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val rank = tierRank(user.tierLabel)
    var session by remember { mutableStateOf(session0) }
    var devices by remember { mutableStateOf(devices0) }
    var rooms by remember { mutableStateOf<List<RoomRow>>(emptyList()) }
    val adminFor = remember { mutableStateMapOf<String, Boolean>() }
    var inRoom by remember { mutableStateOf(true) }
    var target by remember { mutableStateOf<DeviceRow?>(null) }
    var cwd by remember { mutableStateOf("/") }          // room folder
    var rpath by remember { mutableStateOf("") }         // folder on the PC
    val admin = target?.let { adminFor[it.id] } ?: false
    val scope = rememberCoroutineScope()
    val roomName = session.name
    val lines = remember { mutableStateListOf("FileLink terminal · room \"${session0.name}\". Type help for the commands.") }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var liveId by remember { mutableStateOf<String?>(null) }
    var liveSince by remember { mutableStateOf(0L) }
    var liveOn by remember { mutableStateOf(false) }
    var termFg by remember { mutableStateOf<androidx.compose.ui.graphics.Color?>(null) }
    var termBg by remember { mutableStateOf<androidx.compose.ui.graphics.Color?>(null) }
    LaunchedEffect(liveId) { liveOn = false; if (liveId != null) { delay(3500); liveOn = liveId != null } }
    var shell by remember { mutableStateOf("cmd") }
    var tcwd by remember { mutableStateOf("") }
    var installFor by remember { mutableStateOf<String?>(null) }
    var pendingLine by remember { mutableStateOf("") }
    var sendTo by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    val pcs = devices.filter { it.kind != "web" }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetMultipleContents()) { uris ->
        uris.forEach { Transfers.sendLocal(ctx, session, it, cwd, sendTo) }
        if (uris.isNotEmpty()) lines.add("sending ${uris.size} file(s)${sendTo?.let { " to $it" } ?: " to the room"}…")
    }
    LaunchedEffect(session.code) {
        runCatching { rooms = Api.myRooms(user) }
        if (session.code != session0.code) runCatching { devices = Api.devicesFrom(Api.devices(session)) }
    }
    fun help() {
        lines.addAll(listOf(
            "Room",
            "  ls | dir              list folders and files here",
            "  cd <folder>           enter a folder (cd .., cd /)",
            "  pwd                   where you are",
            "  mkdir <name>          create a folder",
            "  send [--to <device>]  pick a file and send it (to the room or one PC)",
            "  get <file>            download a file to this phone",
            "  devices               who is online / offline",
            "  tasks                 everything sent and received",
            "  exec <device> <cmd>   run a command on another PC",
            "PC (live, nothing stored in the cloud)",
            "  cd @<device>          open that PC (also: cd <PC name>)",
            "  ls | cd | pwd         browse its shared folder",
            "  search <text>         find files on that PC",
            "  get <file>            stream a file from that PC to this phone",
            "  admin on | off        admin shell for that PC (other commands run natively)",
            "  cd @ | cd ..          back to the room",
            "  clear",
        ))
    }
    suspend fun pcRoot(d: DeviceRow): String = runCatching { Api.rpc(session, d.id, "info").optString("root") }.getOrDefault("")
    var checking by remember { mutableStateOf<String?>(null) }
    // Never open a PC without proving it is online and answering.
    suspend fun tryEnter(d0: DeviceRow): Boolean {
        checking = "Checking ${d0.name} is online…"
        try {
            val fresh = runCatching { Api.devicesFrom(Api.devices(session)).firstOrNull { it.id == d0.id } }.getOrNull() ?: d0
            if (!fresh.online) { lines.add("error: ${d0.name} is offline. Turn it on and try again."); return false }
            val root = try { Api.rpc(session, d0.id, "info", readTimeoutMs = 15_000).optString("root") }
                catch (e: Exception) { lines.add("error: ${d0.name} did not answer (${errText(e)}). The agent may be closed or the PC asleep."); return false }
            target = fresh; inRoom = false; onTarget(fresh); rpath = root
            lines.add("-> ${d0.name}${if (adminFor[d0.id] == true) " (admin)" else ""}")
            if (root.isNotBlank()) lines.add("   $root")
            return true
        } finally { checking = null }
    }
    // Admin needs a working shell: run a tiny command and wait for the answer first.
    suspend fun tryAdmin(t: DeviceRow, on: Boolean) {
        if (!on) { adminFor[t.id] = false; shell = "cmd"; lines.add("admin mode OFF for ${t.name}"); return }
        checking = "Checking ${t.name} shell…"
        try {
            val fresh = runCatching { Api.devicesFrom(Api.devices(session)).firstOrNull { it.id == t.id } }.getOrNull() ?: t
            if (!fresh.online) { adminFor[t.id] = false; lines.add("error: ${t.name} went offline. Admin mode stays off."); return }
            var out = ""
            try { Api.exec(session, t.id, "echo filelink-ok") { l -> out += l } }
            catch (e: Exception) { adminFor[t.id] = false; lines.add("error: no shell on ${t.name} (${errText(e)}). Admin mode stays off."); return }
            adminFor[t.id] = true
            lines.add("[Success] Admin mode activated on ${t.name}. Type exit to leave.")
        } finally { checking = null }
    }
    fun room() { inRoom = true; target = null; lines.add("-> room \"${session.name}\"") }
    fun fileSize(n: Long) = fmtSize(n)
    fun run(cmd0: String) {
        val cmd = cmd0.trim()
        if (cmd.isBlank()) return
        // A command is still running (a dev server, a prompt): what you type goes to it, not to a new command.
        val running = liveId
        if (busy && running != null && target != null) {
            val t = target!!
            lines.add("\u001B[90m› $cmd\u001B[0m")
            scope.launch { try { if (cmd.lowercase() in setOf("^c", "ctrl+c")) Api.liveStop(session, t.id, running) else Api.liveInput(session, t.id, running, cmd) } catch (e: Exception) { lines.add("error: ${errText(e)}") } }
            return
        }
        if (busy) return
        lines.add("${if (inRoom) "room:$cwd" else (target?.name ?: "pc") + ":" + rpath}${if (admin) "#" else ">"} $cmd")
        val low = cmd.lowercase()
        val word = low.substringBefore(' ')
        val arg = cmd.drop(word.length).trim().trim('"')
        // ---- always ----
        when {
            low == "help" || low == "?" -> { help(); return }
            low == "clear" || low == "cls" -> { lines.clear(); return }
            low == "devices" -> {
                if (pcs.isEmpty()) lines.add("no devices yet") else pcs.forEach { lines.add("${if (it.online) "● online " else "○ offline"}  ${it.name}${if (it.id == current?.id) "   (selected)" else ""}") }
                return
            }
            low == "cd @" || low == "cd .." && !inRoom && !admin || low == "cd room" || low == "exit" && !admin -> { room(); return }
            low == "exit" && admin -> { target?.let { adminFor[it.id] = false }; shell = "cmd"; lines.add("admin mode OFF"); return }
            word == "cd" && arg.startsWith("@") || (word == "cd" && inRoom && pcs.any { it.name.equals(arg, true) }) -> {
                val want = arg.removePrefix("@").trim().trim('"')
                val d = pcs.firstOrNull { it.name.equals(want, true) } ?: pcs.firstOrNull { want.isNotBlank() && it.name.startsWith(want, true) }
                if (d == null) lines.add("error: no PC named \"$want\" in this room. Type devices.") else {
                    if (rank >= 1 && adminFor[d.id] == null) adminFor[d.id] = false
                    busy = true
                    scope.launch { tryEnter(d); busy = false }
                }
                return
            }
            low == "admin on" || low == "admin off" || low == "admin" -> {
                val t = target
                if (t == null) { lines.add("error: go into a PC first (cd @<PC name>)"); return }
                if (rank < 1) { lines.add("error: admin mode is part of Pro"); return }
                busy = true
                scope.launch { tryAdmin(t, low != "admin off"); busy = false }
                return
            }
        }
        // ---- room commands ----
        if (inRoom) {
            busy = true
            scope.launch {
                try {
                    when (word) {
                        "pwd" -> lines.add(cwd)
                        "ls", "dir" -> {
                            val r = Api.ls(session, cwd, user)
                            val (fo, fi) = Api.filesFrom(r)
                            if (fo.isEmpty() && fi.isEmpty()) lines.add("(empty)")
                            fo.forEach { lines.add("${it.name}/") }
                            fi.forEach { lines.add("${it.name}   ${fileSize(it.size)}  from ${it.from}") }
                        }
                        "cd" -> {
                            val next = normPath(cwd, arg).ifBlank { "/" }
                            val r = Api.call("cd", mapOf("path" to next), session = session)
                            cwd = r.optString("path", next).ifBlank { "/" }
                        }
                        "mkdir" -> {
                            if (arg.isBlank()) lines.add("Usage: mkdir <name>") else {
                                Api.call("mkdir", mapOf("path" to cwd, "name" to arg), session = session); lines.add("created $arg/")
                            }
                        }
                        "send" -> {
                            val i = low.indexOf("--to")
                            sendTo = if (i >= 0) cmd.substring(i + 4).trim().trim('"').ifBlank { null } else null
                            picker.launch("*/*"); lines.add("choose a file in the picker…")
                        }
                        "get" -> {
                            if (arg.isBlank()) lines.add("Usage: get <file name>") else {
                                val (_, fi) = Api.filesFrom(Api.ls(session, cwd, user))
                                val m = fi.firstOrNull { it.name.equals(arg, true) } ?: fi.firstOrNull { it.name.startsWith(arg, true) }
                                if (m == null) lines.add("error: no file named \"$arg\" in $cwd") else {
                                    Transfers.downloadRoom(ctx, session, user, m.id, m.name); lines.add("downloading ${m.name} to this phone (see the Download button)")
                                }
                            }
                        }
                        "tasks" -> {
                            val r = Api.call("tasks", session = session)
                            fun dump(title: String, k: String, who: String) {
                                lines.add(title); val a = r.optJSONArray(k) ?: JSONArray()
                                if (a.length() == 0) lines.add("  nothing yet")
                                for (x in 0 until minOf(a.length(), 15)) { val o = a.getJSONObject(x); lines.add("  ${o.optString("file_name")} ${if (who == "to") "→ " + o.optString("to_name").ifBlank { "everyone" } else "from " + o.optString("from_name")}  [${o.optString("status")}]") }
                            }
                            dump("Sent", "sent", "to"); dump("Received", "received", "from")
                        }
                        "exec" -> {
                            val rest = arg
                            val d = pcs.filter { rest.startsWith(it.name + " ", true) }.maxByOrNull { it.name.length }
                            if (d == null) lines.add("Usage: exec <device> <command>   (devices lists them)") else {
                                Api.exec(session, d.id, rest.drop(d.name.length).trim()) { l -> l.split("\n").forEach { lines.add(it.trimEnd()) } }
                            }
                        }
                        else -> lines.add("error: unknown room command \"$word\". Type help, or cd @<PC> to run commands on a PC.")
                    }
                } catch (e: Exception) { lines.add("error: ${errText(e)}") }
                busy = false
            }
            return
        }
        // ---- inside a PC ----
        val t = target ?: return
        val browse = !admin && word in setOf("ls", "dir", "cd", "pwd", "search", "get")
        val getInAdmin = admin && word == "get"
        if (browse || getInAdmin) {
            busy = true
            scope.launch {
                try {
                    when (word) {
                        "pwd" -> lines.add("@${t.name}:$rpath")
                        "ls", "dir" -> {
                            val r = Api.rpc(session, t.id, "list", mapOf("path" to rpath))
                            val fo = r.optJSONArray("folders") ?: JSONArray(); val fi = r.optJSONArray("files") ?: JSONArray()
                            if (fo.length() == 0 && fi.length() == 0) lines.add("(empty)")
                            for (x in 0 until fo.length()) lines.add("${fo.getJSONObject(x).optString("name")}/")
                            for (x in 0 until fi.length()) fi.getJSONObject(x).let { lines.add("${it.optString("name")}   ${fileSize(it.optLong("size"))}") }
                        }
                        "cd" -> { val next = normPath(rpath, arg); Api.rpc(session, t.id, "list", mapOf("path" to next)); rpath = next }
                        "search" -> {
                            if (arg.isBlank()) lines.add("Usage: search <text>") else {
                                val m = Api.rpc(session, t.id, "search", mapOf("path" to rpath, "query" to arg)).optJSONArray("matches") ?: JSONArray()
                                if (m.length() == 0) lines.add("no matches")
                                for (x in 0 until minOf(m.length(), 60)) m.getJSONObject(x).let { lines.add(it.optString("path") + if (it.optBoolean("dir")) "/" else "") }
                            }
                        }
                        "get" -> {
                            if (arg.isBlank()) lines.add("Usage: get <file name>") else {
                                val full = if (arg.startsWith("/") || Regex("^[a-zA-Z]:.*").matches(arg)) arg else normPath(rpath, arg)
                                Transfers.downloadPc(ctx, session, t, full); lines.add("pulling $full from ${t.name} to this phone…")
                            }
                        }
                    }
                } catch (e: Exception) { lines.add("error: ${errText(e)}") }
                busy = false
            }
            return
        }
        val sh = if (admin) Shell.of(shell) else Shell.CMD
        if (sh == Shell.CMD) cmdColor(cmd)?.let { (bg, fg) -> termBg = bg; termFg = fg; return }
        busy = true
        scope.launch {
            try {
                if (admin) lines.add("${t.name} ${sh.prompt} $cmd")
                val out = Api.runShell(session, t.id, sh, cmd, tcwd, onCall = { liveId = it; liveSince = System.currentTimeMillis() }) { l -> lines.add(l) }
                out.cwd?.let { tcwd = it }
                if (out.missing != null) { installFor = out.missing; pendingLine = cmd; lines.add("${if (out.missing == "python") "Python" else "Node.js"} is not installed on ${t.name}.") }
            } catch (e: Exception) { lines.add("error: ${errText(e)}") }
            busy = false; liveId = null
        }
    }
    fun installRt() {
        val w = installFor ?: return; val t = target ?: return
        installFor = null; busy = true
        scope.launch {
            lines.add("\u001B[36mInstalling ${if (w == "python") "Python" else "Node.js"} on ${t.name} with PowerShell…\u001B[0m")
            try {
                val ok = Api.installRuntime(session, t.id, w) { lines.add(it) }
                if (ok) { lines.add("\u001B[32mInstalled. Run your line again.\u001B[0m") } else lines.add("\u001B[31mCould not install it.\u001B[0m")
            } catch (e: Exception) { lines.add("error: ${errText(e)}") }
            busy = false
        }
    }
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) list.animateScrollToItem(lines.size - 1) }
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        if (rooms.size > 1) {
            Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.MeetingRoom, null, Modifier.size(18.dp))
                rooms.forEach { r ->
                    FilterChip(r.code == session.code, onClick = {
                        if (r.code == session.code || busy) return@FilterChip
                        busy = true
                        scope.launch {
                            try {
                                val s = if (r.code == session0.code) session0 else Api.enterRoom(r.code, user, store ?: Api.store!!)
                                session = s; devices = Api.devicesFrom(Api.devices(s)); cwd = "/"; target = null; inRoom = true
                                lines.add("-> room \"${s.name}\"")
                            } catch (e: Exception) { lines.add("error: ${errText(e)}") }
                            busy = false
                        }
                    }, label = { Text(r.name, maxLines = 1) })
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Admin mode", style = MaterialTheme.typography.labelLarge)
            Switch(checked = admin, enabled = rank >= 1 && target != null, onCheckedChange = { on -> target?.let { t -> if (!busy) { busy = true; scope.launch { tryAdmin(t, on); busy = false } } } })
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
            (if (inRoom) listOf("help", "ls", "pwd", "send", "tasks", "devices") + pcs.take(4).map { "cd @${it.name}" } else if (admin) listOf("help", "dir", "whoami", "ipconfig", "tasklist", "hostname", "systeminfo", "exit") else listOf("help", "ls", "pwd", "admin", "cd ..")).forEach { c ->
                AssistChip(onClick = { run(c) }, label = { Text(c) })
            }
        }
        if (liveOn && target != null) LiveBanner(onStop = { val id = liveId; val t = target; if (id != null && t != null) scope.launch { try { Api.liveStop(session, t.id, id) } catch (e: Exception) { lines.add("error: ${errText(e)}") } } })
        Surface(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), shape = RoundedCornerShape(8.dp), color = termBg ?: MaterialTheme.colorScheme.surfaceContainerHigh) {
            LazyColumn(state = list, contentPadding = PaddingValues(12.dp)) {
                items(lines) { l ->
                    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
                    Text(ansiString(l, if (l.startsWith("error")) MaterialTheme.colorScheme.error else if (l.startsWith("[Success]") || l.startsWith("->")) MaterialTheme.colorScheme.primary else (termFg ?: MaterialTheme.colorScheme.onSurface), dark),
                        fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                }
            }
        }
        if (installFor != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { installRt() }) { Text("Install ${if (installFor == "python") "Python" else "Node.js"} with PowerShell") }
            TextButton(onClick = { installFor = null }) { Text("Not now") }
        }
        if (checking != null) { Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)); Text(checking ?: "", style = MaterialTheme.typography.bodySmall) } }
        else if (busy) LoadingRow()
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, { input = it }, singleLine = true, modifier = Modifier.weight(1f), placeholder = { Text(if (inRoom) "room> help, ls, get, send, cd @<PC>" else "${target?.name}> command") }, shape = RoundedCornerShape(8.dp))
            Spacer(Modifier.width(8.dp))
            FilledIconButton(onClick = { run(input.trim()); input = "" }, enabled = input.isNotBlank() && (!busy || liveId != null)) { Icon(Icons.Filled.PlayArrow, "Run") }
        }
    }
}

// ───────────────────────── Open file / link ─────────────────────────

@Composable
fun OpenLinkSection(session: RoomSession, target: DeviceRow, team: List<DeviceRow> = listOf(target)) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var path by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    fun open(what: String, label: String) {
        scope.launch {
            busy = true
            note = try {
                team.forEach { Api.exec(session, it.id, "start \"\" \"${cmdQuote(what)}\"") { } }
                "$label opened on ${if (team.size > 1) "${team.size} PCs" else target.name}"
            } catch (e: Exception) { errText(e) }
            busy = false
        }
    }
    fun openFromPhone(uri: android.net.Uri) {
        scope.launch {
            busy = true
            val names = team.joinToString { it.name }
            note = try {
                team.forEach { d ->
                    var p = ""
                    val job = Transfers.start(uri.lastPathSegment?.substringAfterLast('/') ?: "file", "send", d.name, { j ->
                        p = Api.pushFileToPc(ctx, session, d, uri) { done, of -> j.update(done, of) }
                    })
                    job.coJob?.join()
                    if (job.status != "done") throw ApiException(job.note.ifBlank { "Could not send the file to ${d.name}" }, 500)
                    Api.exec(session, d.id, "start \"\" \"${cmdQuote(p)}\"") { }
                }
                "Sent from this phone and opened on $names"
            } catch (e: Exception) { errText(e) }
            busy = false
        }
    }
    if (picking) FileLinkPicker(onDismiss = { picking = false }, onPicked = { uris -> picking = false; uris.firstOrNull()?.let { openFromPhone(it) } })
    var mode by remember { mutableStateOf<String?>(null) } // null shows the three choices
    val who = if (team.size > 1) "${team.size} PCs" else target.name
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (mode == null) {
            Text("What do you want to open on $who?", fontWeight = FontWeight.SemiBold)
            listOf(
                Triple("phone", Icons.Filled.PhoneAndroid, "Upload from this phone" to "Pick a photo, video or file. It is sent to the PC, then opened there."),
                Triple("path", Icons.Filled.FolderOpen, "Type a path" to "A file, folder or program already on the PC."),
                Triple("link", Icons.Filled.Link, "Open a link" to "A web address, opened in the PC's browser."),
            ).forEach { (k, icon, tx) ->
                Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().clickable { mode = k; note = null }) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(tx.first, fontWeight = FontWeight.Medium)
                            Text(tx.second, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Icon(Icons.Filled.ChevronRight, null)
                    }
                }
            }
        } else {
            TextButton(onClick = { mode = null; note = null }) { Icon(Icons.Filled.ArrowBack, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Other options") }
        }
        if (mode == "link") {
            Text("Open a web address in the PC's browser", fontWeight = FontWeight.SemiBold)
            OutlinedTextField(url, { url = it.trim() }, singleLine = true, label = { Text("https://…") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp))
            Button(
                onClick = { open(if (url.startsWith("http")) url else "https://$url", "Link") },
                enabled = !busy && url.length > 3, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(8.dp),
            ) { Icon(Icons.Filled.Link, null); Spacer(Modifier.width(8.dp)); Text("Open link") }
        }
        if (mode == "phone") {
            Text("Open a file from this phone", fontWeight = FontWeight.SemiBold)
            Text("The file is sent to $who first, then opened there.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = { picking = true }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(8.dp)) {
                Icon(Icons.Filled.PhoneAndroid, null); Spacer(Modifier.width(8.dp)); Text("Choose a file from this phone")
            }
        }
        if (mode == "path") {
            Text("Open a file, folder or program on the PC", fontWeight = FontWeight.SemiBold)
            OutlinedTextField(path, { path = it }, singleLine = true, label = { Text("C:\\Users\\Me\\Documents\\report.pdf") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp))
            Button(onClick = { open(path.trim(), "File") }, enabled = !busy && path.isNotBlank(), modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(8.dp)) {
                Icon(Icons.Filled.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Open on PC")
            }
        }
        if (busy) LoadingRow()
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

/** 1536 → "1.5 KB"; 8589934592 → "8 GB". */
fun fmtBytes(b: Double): String {
    if (b < 1024) return "${b.toLong()} B"
    val u = arrayOf("KB", "MB", "GB", "TB", "PB")
    var v = b / 1024; var i = 0
    while (v >= 1024 && i < u.lastIndex) { v /= 1024; i++ }
    val t = if (v >= 100 || v == Math.floor(v)) "%.0f".format(v) else "%.1f".format(v)
    return "$t ${u[i]}"
}

/** System details, with memory and disks in MB / GB / TB instead of raw byte counts. */
internal fun pcRows(o: JSONObject): List<Pair<String, String>> {
    val out = mutableListOf<Pair<String, String>>()
    fun put(k: String, v: String?) { if (!v.isNullOrBlank()) out.add(k to v) }
    put("Computer", o.optString("hostname"))
    put("Operating system", o.optString("os").ifBlank { o.optString("osVersion") })
    put("Processor", o.optString("cpu"))
    val total = o.optDouble("ramTotal", 0.0); val used = o.optDouble("ramUsed", 0.0)
    if (total > 0) put("Memory (RAM)", "${fmtBytes(used)} used of ${fmtBytes(total)} · ${(used / total * 100).toInt()}%")
    put("Uptime", o.optString("uptime"))
    o.optJSONArray("drives")?.let { a ->
        for (i in 0 until a.length()) {
            val d = a.optJSONObject(i) ?: continue
            val t = d.optDouble("total", 0.0); val f = d.optDouble("free", 0.0)
            if (t > 0) put("Storage ${d.optString("letter")}", "${fmtBytes(f)} free of ${fmtBytes(t)} · ${((t - f) / t * 100).toInt()}% used")
        }
    }
    o.optJSONArray("network")?.let { a ->
        for (i in 0 until a.length()) {
            val n = a.optJSONObject(i) ?: continue
            put("Network ${n.optString("name")}", listOf(n.optString("ip"), n.optString("mac")).filter { it.isNotBlank() }.joinToString(" · "))
        }
    }
    val known = setOf("hostname", "os", "osVersion", "cpu", "ramTotal", "ramUsed", "uptime", "drives", "network")
    val rest = JSONObject()
    o.keys().forEach { k -> if (k !in known) rest.put(k, o.get(k)) }
    out.addAll(flatten(rest).map { (k, v) ->
        val n = v.toDoubleOrNull()
        if (n != null && n >= 1_000_000 && Regex("(?i)ram|memory|size|space|free|total|used|bytes|disk|storage").containsMatchIn(k)) k to fmtBytes(n) else k to v
    })
    return out
}

@Composable
fun PcInfoSection(session: RoomSession, target: DeviceRow) {
    var rows by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(target.id, tick) {
        rows = null; err = null
        if (target === NoPc) { rows = listOf("Computer", "Windows", "Processor", "Memory", "Graphics", "Disks", "Network", "On for").map { it to "—" }; return@LaunchedEffect }
        try { rows = pcRows(Api.rpc(session, target.id, "sysinfo")) } catch (e: Exception) { err = errText(e) }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("About ${target.name}", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton(onClick = { tick++ }) { Icon(Icons.Filled.Refresh, "Refresh") }
        }
        if (rows == null && err == null) LoadingRow()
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
        if (loading) LoadingRow()
        note?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.primary) }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(apps) { a ->
                Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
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
fun DisplaySection(session: RoomSession, target: DeviceRow, rank: Int) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var camera by remember { mutableStateOf(false) }
    var pic by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var picBytes by remember { mutableStateOf<ByteArray?>(null) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var recording by remember { mutableStateOf(false) }
    var started by remember { mutableStateOf(0L) }
    var elapsed by remember { mutableStateOf(0) }
    var saved by remember { mutableStateOf<String?>(null) } // video path on the PC after stopping
    val canRecord = rank >= 2

    LaunchedEffect(recording) { while (recording) { elapsed = ((System.currentTimeMillis() - started) / 1000).toInt(); kotlinx.coroutines.delay(500) } }

    fun snap() {
        scope.launch {
            busy = true; err = null; note = null
            try {
                val r = Api.rpc(session, target.id, "screenshot", if (camera) mapOf("source" to "camera") else mapOf("preview" to true))
                val e = r.optString("error"); if (e.isNotBlank()) throw ApiException(e, 500)
                val img = r.optString("image").ifBlank { r.optString("data") }.substringAfter("base64,")
                if (img.isBlank()) throw ApiException("The PC sent no picture", 500)
                val bytes = Base64.decode(img, Base64.DEFAULT)
                pic = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw ApiException("The picture could not be read", 500)
                picBytes = bytes
            } catch (e: Exception) { err = errText(e) }
            busy = false
        }
    }
    fun startRec() {
        scope.launch {
            busy = true; err = null; note = null; saved = null
            try {
                val r = Api.control(session, target.id, "recordStart", mapOf("source" to if (camera) "camera" else "screen")).optJSONObject("result")
                val e = r?.optString("error").orEmpty(); if (e.isNotBlank()) throw ApiException(e, 500)
                recording = true; started = System.currentTimeMillis(); elapsed = 0
            } catch (e: Exception) { err = errText(e) }
            busy = false
        }
    }
    fun stopRec() {
        scope.launch {
            busy = true; err = null
            try {
                val r = Api.control(session, target.id, "recordStop").optJSONObject("result")
                val e = r?.optString("error").orEmpty(); if (e.isNotBlank()) throw ApiException(e, 500)
                recording = false
                saved = r?.optString("relPath")?.ifBlank { null } ?: throw ApiException("The PC did not say where the video is", 500)
            } catch (e: Exception) { err = errText(e); recording = false }
            busy = false
        }
    }
    fun saveToGallery() {
        val bytes = picBytes ?: return
        scope.launch {
            note = try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val name = "FileLink-${if (camera) "camera" else "screen"}-${System.currentTimeMillis()}.jpg"
                    if (android.os.Build.VERSION.SDK_INT >= 29) {
                        val v = android.content.ContentValues().apply {
                            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name); put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/FileLink")
                        }
                        val uri = ctx.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)!!
                        ctx.contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
                    } else {
                        val dir = java.io.File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES), "FileLink").apply { mkdirs() }
                        java.io.File(dir, name).writeBytes(bytes)
                    }
                }
                "Saved to your gallery (Pictures/FileLink)"
            } catch (e: Exception) { "Could not save: ${e.message}" }
        }
    }
    fun pictureToCloud() {
        val bytes = picBytes ?: return
        val f = java.io.File(ctx.cacheDir, "FileLink-${if (camera) "camera" else "screen"}-${System.currentTimeMillis()}.jpg").also { it.writeBytes(bytes) }
        Transfers.sendLocal(ctx, session, android.net.Uri.fromFile(f), "/", null)
        note = "Saving to the cloud — see Send / Receive for progress"
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (!camera && canRecord) RecorderCard(session, target, "screen")
        // Viewfinder
        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 10f)) {
            Box(contentAlignment = Alignment.Center) {
                val p = pic
                if (p != null) Image(p.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(if (camera) Icons.Filled.PhotoCamera else Icons.Filled.DesktopWindows, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Text(if (camera) "Camera of ${target.name}" else "Screen of ${target.name}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (busy) ClaudeSpinner()
                if (recording) Surface(shape = RoundedCornerShape(8.dp), color = androidx.compose.ui.graphics.Color(0xCC000000), modifier = Modifier.align(Alignment.TopStart).padding(12.dp)) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(androidx.compose.ui.graphics.Color.Red))
                        Spacer(Modifier.width(8.dp))
                        Text("REC %d:%02d".format(elapsed / 60, elapsed % 60), color = androidx.compose.ui.graphics.Color.White, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            SingleChoiceSegmentedButtonRow {
                SegmentedButton(!camera, { if (!recording) camera = false }, SegmentedButtonDefaults.itemShape(0, 2), icon = { Icon(Icons.Filled.DesktopWindows, null, Modifier.size(18.dp)) }) { Text("Screen") }
                SegmentedButton(camera, { if (!recording) camera = true }, SegmentedButtonDefaults.itemShape(1, 2), icon = { Icon(Icons.Filled.PhotoCamera, null, Modifier.size(18.dp)) }) { Text("Camera") }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { snap() }, enabled = !busy && !recording, modifier = Modifier.weight(1f).height(54.dp), shape = RoundedCornerShape(8.dp)) {
                Icon(Icons.Filled.PhotoCamera, null); Spacer(Modifier.width(8.dp)); Text(if (camera) "Shoot" else "Capture")
            }
            // The screen is recorded by the card below, for as long as you like; this button is for the camera.
            if (!camera) Unit else if (!recording) FilledTonalButton(
                onClick = { if (canRecord) startRec() else err = "Recording is part of Extended. Open Settings → Plans." },
                enabled = !busy, modifier = Modifier.weight(1f).height(54.dp), shape = RoundedCornerShape(8.dp),
            ) {
                Icon(if (canRecord) Icons.Filled.FiberManualRecord else Icons.Filled.Lock, null, tint = if (canRecord) androidx.compose.ui.graphics.Color.Red else LocalContentColor.current)
                Spacer(Modifier.width(8.dp)); Text(if (canRecord) "Record" else "Record · Extended")
            } else Button(
                onClick = { stopRec() }, enabled = !busy, modifier = Modifier.weight(1f).height(54.dp), shape = RoundedCornerShape(8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = androidx.compose.ui.graphics.Color(0xFFB3261E)),
            ) { Icon(Icons.Filled.Stop, null); Spacer(Modifier.width(8.dp)); Text("Stop") }
        }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        note?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

        if (pic != null && !recording) {
            Text("This picture", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { saveToGallery() }, shape = RoundedCornerShape(8.dp)) { Icon(Icons.Filled.Download, null); Spacer(Modifier.width(6.dp)); Text("Download") }
                OutlinedButton(onClick = { pictureToCloud() }, shape = RoundedCornerShape(8.dp)) { Icon(Icons.Filled.CloudUpload, null); Spacer(Modifier.width(6.dp)); Text("Save to cloud") }
            }
        }
        saved?.let { path ->
            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Videocam, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(10.dp))
                        Column { Text("Recording finished", fontWeight = FontWeight.SemiBold); Text(path.substringAfterLast('/'), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { Transfers.pcPush(session, target, path, null); note = "Saving to the cloud — see Send / Receive" }, shape = RoundedCornerShape(8.dp)) {
                            Icon(Icons.Filled.CloudUpload, null); Spacer(Modifier.width(6.dp)); Text("Save to cloud")
                        }
                        OutlinedButton(onClick = { Transfers.downloadPc(ctx, session, target, path); note = "Downloading — see Send / Receive" }, shape = RoundedCornerShape(8.dp)) {
                            Icon(Icons.Filled.Download, null); Spacer(Modifier.width(6.dp)); Text("Download")
                        }
                    }
                }
            }
        }
        Text("The PC shows a small notice when its screen or camera is used. Recording needs ffmpeg on the PC and stops by itself after 3 minutes.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// ───────────────────────── Agent ─────────────────────────

internal suspend fun latestAgentVersion(): String? = withContext(Dispatchers.IO) {
    for (base in listOf("https://filelinkhub.netlify.app")) {
        try {
            val c = java.net.URL("$base/cli/manifest.json?t=${System.currentTimeMillis()}").openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000
            if (c.responseCode == 200) return@withContext JSONObject(c.inputStream.bufferedReader().readText()).optString("version").ifBlank { null }
        } catch (_: Exception) { }
    }
    null
}

internal fun versionBehind(have: String, latest: String): Boolean {
    fun p(v: String) = Regex("^(\\d+)\\.(\\d+)\\.(\\d+)").find(v)?.groupValues?.drop(1)?.map { it.toInt() } ?: listOf(0, 0, 0)
    val a = p(have); val b = p(latest)
    for (k in 0..2) if (a[k] != b[k]) return a[k] < b[k]
    return false
}

@Composable
fun AgentSection(session: RoomSession, target: DeviceRow, team: List<DeviceRow> = listOf(target)) {
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    // Update check: null = not started, "checking" with a step text, then "latest" or "available", then "updating".
    var phase by remember { mutableStateOf<String?>(null) }
    var step by remember { mutableStateOf("") }
    var latest by remember { mutableStateOf<String?>(null) }
    var upPct by remember { mutableStateOf(0f) }
    var upText by remember { mutableStateOf("") }
    var logLines by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var canRepair by remember { mutableStateOf(false) }
    fun runUpdate(kind: String?, repair: Boolean = false) {
        phase = "updating"; logLines = emptyList(); note = null; canRepair = false
        scope.launch {
            val bad = mutableListOf<String>()
            if (repair) {
                // The PC's own updater cannot finish: swap the agent file by hand (checked first), then restart it.
                upPct = 0.1f; upText = "Replacing the agent file on ${target.name}…"
                team.forEach { d ->
                    try {
                        var out = ""
                        Api.exec(session, d.id, repairAgentCommand(), 180_000L) { out += it + "\n" }
                        val ver = Regex("__FLREPAIRED__([0-9.]+)").find(out)?.groupValues?.get(1)
                        if (ver == null) bad.add("${d.name}: ${Regex("ERR: (.*)").find(out)?.groupValues?.get(1) ?: "the repair did not finish"}")
                        else { logLines = logLines + ("ok" to "${d.name}: v$ver is in place, restarting…"); Api.control(session, d.id, "restartAgent") }
                    } catch (e: Exception) { bad.add("${d.name}: ${errText(e)}") }
                }
            } else team.forEach { d -> try { Api.control(session, d.id, "updateAgent", if (kind != null) mapOf("clientKind" to kind) else emptyMap()) } catch (e: Exception) { bad.add("${d.name}: ${errText(e)}") } }
            if (bad.isNotEmpty()) { note = bad.joinToString("\n"); phase = null; return@launch }
            // Follow the update live: the PC reports each step (check, download, verify, install) and the app shows them as they happen.
            val t0 = System.currentTimeMillis(); var wentOffline = false; var done = false; var failed = false
            upPct = 0.03f; upText = "Update sent to ${target.name}…"
            while (System.currentTimeMillis() - t0 < 240_000 && !done) {
                delay(1500)
                val st = runCatching { Api.control(session, target.id, "updateStatus").optJSONObject("result") }.getOrNull()
                if (st != null && st.optJSONArray("lines") != null) {
                    val arr = st.getJSONArray("lines")
                    logLines = (0 until arr.length()).map { i -> arr.getJSONObject(i).let { o -> o.optString("kind") to o.optString("text") } }
                    if (st.optString("phase") == "error" && !st.optBoolean("active")) {
                        val why = st.optString("text").ifBlank { "The update did not finish" }
                        upText = why; failed = true; done = true
                    } else if (st.optBoolean("active") || st.optString("phase") == "restart") { upPct = (st.optInt("pct") / 100f).coerceIn(0.03f, 0.99f); upText = st.optString("text").ifBlank { upText } }
                }
                val fresh = runCatching { Api.devicesFrom(Api.devices(session)).firstOrNull { it.id == target.id } }.getOrNull()
                val lt = latest
                when {
                    fresh == null -> {}
                    fresh.online && lt != null && fresh.version.isNotBlank() && !versionBehind(fresh.version, lt) -> { upPct = 1f; upText = "Updated to v${fresh.version}"; done = true; logLines = logLines + ("ok" to "Now running v${fresh.version}") }
                    !fresh.online -> { wentOffline = true; upPct = 0.95f; upText = "Restarting ${target.name}…" }
                    wentOffline -> { upPct = 0.98f; upText = "Starting the new version…" }
                }
            }
            if (failed) canRepair = true
            note = if (failed) "Update failed: $upText" else if (done) "FileLink on ${target.name} is now v$latest." else "Still updating. It can take a few more minutes; check again soon."
            delay(2500); phase = null
        }
    }
    fun send(cmd: String, ok: String) {
        scope.launch {
            busy = true
            val bad = mutableListOf<String>()
            team.forEach { d -> try { Api.control(session, d.id, cmd) } catch (e: Exception) { bad.add("${d.name}: ${errText(e)}") } }
            note = if (bad.isEmpty()) (if (team.size > 1) "$ok (${team.size} PCs)" else ok) else bad.joinToString("\n")
            busy = false
        }
    }
    fun check() {
        scope.launch {
            phase = "checking"; note = null
            step = "Checking the version on ${target.name}…"; delay(1100)
            step = "Looking for a new update…"
            val l = latestAgentVersion(); delay(900)
            latest = l
            phase = when {
                l == null -> { note = "Could not reach the update server. Try again."; null }
                target.version.isBlank() -> "available"
                versionBehind(target.version, l) -> "available"
                else -> "latest"
            }
        }
    }
    LaunchedEffect(target.id) { if (latest == null) latest = latestAgentVersion() }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("FileLink on ${target.name}" + if (target.version.isNotBlank()) " · v${target.version}" else "", color = MaterialTheme.colorScheme.onSurfaceVariant)
        // CLI and desktop app can run on the same PC: show each one with its own version and an Update button.
        val clients = target.clients.filter { it.first == "cli" || it.first == "desktop-app" || it.first == "agent" }.distinctBy { it.first }
        if (clients.size > 1 || (clients.isNotEmpty() && phase == null && latest != null)) Card(shape = RoundedCornerShape(8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Running on ${target.name}", fontWeight = FontWeight.SemiBold)
                clients.forEach { (kind, ver) ->
                    val name = when (kind) { "cli" -> "CLI"; "desktop-app" -> "Desktop app"; else -> "Agent" }
                    val behind = latest != null && (ver.isBlank() || versionBehind(ver, latest!!))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(name, fontWeight = FontWeight.Medium)
                            Text(
                                "Current ${if (ver.isBlank()) "unknown" else "v$ver"}" + (latest?.let { " · Latest v$it" } ?: ""),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (latest == null) Text("Check to compare", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else if (!behind) Icon(Icons.Filled.CheckCircle, "Up to date", tint = MaterialTheme.colorScheme.primary)
                        else FilledTonalButton(enabled = !busy && phase != "updating", onClick = { runUpdate(kind) }) { Text("Update") }
                    }
                }
            }
        }
        when (phase) {
            "checking" -> Card(shape = RoundedCornerShape(8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    ClaudeSpinner(Modifier.size(32.dp)); Spacer(Modifier.width(16.dp)); Text(step, fontWeight = FontWeight.Medium)
                }
            }
            "latest" -> Card(shape = RoundedCornerShape(8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(14.dp))
                    Column { Text("Up to date", fontWeight = FontWeight.SemiBold); Text("v${target.version} is the latest version.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            "available" -> Card(shape = RoundedCornerShape(8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.SystemUpdate, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(14.dp))
                        Column { Text("Update available", fontWeight = FontWeight.SemiBold); Text("${if (target.version.isBlank()) "Current version unknown" else "v${target.version}"} → v$latest", style = MaterialTheme.typography.bodySmall) }
                    }
                    Button(onClick = { runUpdate(null)
                    }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(8.dp)) { Text("Update to v$latest") }
                }
            }
            "updating" -> Card(shape = RoundedCornerShape(8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (upPct < 1f) ClaudeSpinner(Modifier.size(28.dp)) else Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(14.dp)); Text(upText.ifBlank { "Sending the update to ${target.name}…" }, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        Text("${(upPct * 100).toInt()}%", style = MaterialTheme.typography.labelLarge)
                    }
                    LinearProgressIndicator(progress = { upPct }, modifier = Modifier.fillMaxWidth())
                    if (logLines.isNotEmpty()) Surface(shape = RoundedCornerShape(8.dp), color = androidx.compose.ui.graphics.Color(0xFF0D1117)) {
                        Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState(), reverseScrolling = true).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            logLines.takeLast(30).forEach { (k, t) ->
                                Text("[update] $t", fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp,
                                    color = when (k) { "ok" -> androidx.compose.ui.graphics.Color(0xFF3FB950); "err" -> androidx.compose.ui.graphics.Color(0xFFF85149); "warn" -> androidx.compose.ui.graphics.Color(0xFFD29922); else -> androidx.compose.ui.graphics.Color(0xFF58A6FF) })
                            }
                        }
                    }
                }
            }
        }
        FilledTonalButton(onClick = { check() }, enabled = !busy && phase != "checking" && phase != "updating", modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(8.dp)) {
            Icon(Icons.Filled.SystemUpdate, null); Spacer(Modifier.width(12.dp)); Text("Check for updates", Modifier.weight(1f))
        }
        if (canRepair && phase == null) Button(onClick = { runUpdate(null, true) }, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(8.dp)) {
            Icon(Icons.Filled.Build, null); Spacer(Modifier.width(12.dp)); Text("Repair and update", Modifier.weight(1f))
        }
        FilledTonalButton(onClick = { send("restartAgent", "Restarting FileLink on ${target.name}") }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(8.dp)) {
            Icon(Icons.Filled.Refresh, null); Spacer(Modifier.width(12.dp)); Text("Restart FileLink", Modifier.weight(1f))
        }
        FilledTonalButton(
            onClick = { confirm = Triple("removeAgent", "Stop and remove FileLink?", "It stops running on ${target.name} and is removed from the room. Install it again to reconnect.") },
            enabled = !busy, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(8.dp),
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer),
        ) { Icon(Icons.Filled.DeleteForever, null); Spacer(Modifier.width(12.dp)); Text("Stop and remove FileLink", Modifier.weight(1f)) }
        OutlinedButton(onClick = { send("flushDns", "DNS cache cleared") }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(8.dp)) {
            Icon(Icons.Filled.Dns, null); Spacer(Modifier.width(12.dp)); Text("Clear DNS cache", Modifier.weight(1f))
        }
        if (busy) LoadingRow()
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
        if (events == null && err == null) LoadingRow()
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
