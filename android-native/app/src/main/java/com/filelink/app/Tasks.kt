package com.filelink.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

internal fun tierRank(label: String): Int {
    val l = label.lowercase()
    return if (l.contains("extended")) 2 else if (l.contains("pro")) 1 else 0
}

private data class Proc(val pid: String, val name: String, val ram: Double, val icon: String?, val title: String?, val ppid: String?, val profile: String?)

private class AppGroup(val exe: String, val label: String, val icon: String?, val ram: Double, val pids: List<String>, val titles: List<String>)
private class ProfileGroup(val name: String, val tabs: List<String>, val pids: List<String>, val ram: Double)
private class BrowserGroup(val exe: String, val label: String, val icon: String?, val profiles: List<ProfileGroup>, val ram: Double)

private val BROWSERS = mapOf(
    "chrome.exe" to "Google Chrome", "msedge.exe" to "Microsoft Edge", "firefox.exe" to "Mozilla Firefox", "brave.exe" to "Brave",
    "opera.exe" to "Opera", "opera_gx.exe" to "Opera GX", "vivaldi.exe" to "Vivaldi", "chromium.exe" to "Chromium", "arc.exe" to "Arc",
)
private val SYSTEM = setOf(
    "explorer.exe_no", "applicationframehost.exe", "textinputhost.exe", "searchhost.exe", "startmenuexperiencehost.exe", "shellexperiencehost.exe",
    "lockapp.exe", "systemsettings.exe_no", "dwm.exe", "svchost.exe", "conhost.exe", "runtimebroker.exe",
)
private val FRIENDLY = mapOf(
    "explorer.exe" to "Windows Explorer", "code.exe" to "Visual Studio Code", "winword.exe" to "Microsoft Word", "excel.exe" to "Microsoft Excel",
    "powerpnt.exe" to "Microsoft PowerPoint", "outlook.exe" to "Microsoft Outlook", "teams.exe" to "Microsoft Teams", "notepad.exe" to "Notepad", "filelink.exe" to "FileLink",
    "calculatorapp.exe" to "Calculator", "windowsterminal.exe" to "Windows Terminal", "cmd.exe" to "Command Prompt", "powershell.exe" to "Windows PowerShell",
    "telegram.exe" to "Telegram", "whatsapp.exe" to "WhatsApp", "discord.exe" to "Discord", "spotify.exe" to "Spotify", "vlc.exe" to "VLC media player",
)

internal fun pretty(exe: String): String {
    (FRIENDLY[exe.lowercase()] ?: BROWSERS[exe.lowercase()])?.let { return it }
    val base = exe.removeSuffix(".exe").removeSuffix(".EXE").replace('_', ' ').replace('-', ' ').trim()
    if (base.isEmpty()) return exe
    return if (base.any { it.isUpperCase() }) base else base.replaceFirstChar { it.uppercase() }
}

private fun parseProcs(j: JSONObject): List<Proc> {
    val a = j.optJSONArray("processes") ?: return emptyList()
    return (0 until a.length()).map {
        val o = a.getJSONObject(it)
        Proc(
            o.optString("pid"), o.optString("name"), o.optDouble("ram", 0.0),
            o.optString("icon").ifBlank { null }, o.optString("windowTitle").trim().ifBlank { null },
            o.optString("ppid").ifBlank { null }, o.optString("profile").ifBlank { null },
        )
    }
}

private fun humanSize(b: Double): String = when {
    b >= 1073741824 -> "%.1f GB".format(b / 1073741824)
    b >= 1048576 -> "%.0f MB".format(b / 1048576)
    else -> "%.0f KB".format(b / 1024)
}

private fun groupApps(ps: List<Proc>): List<AppGroup> =
    ps.filter { it.title != null && it.name.lowercase() !in BROWSERS && it.name.lowercase() !in SYSTEM }
        .groupBy { it.name.lowercase() }
        .map { (exe, list) ->
            AppGroup(exe, pretty(list.first().name), list.firstNotNullOfOrNull { it.icon }, list.sumOf { it.ram }, list.map { it.pid }, list.mapNotNull { it.title }.distinct())
        }.sortedByDescending { it.ram }

private fun groupBrowsers(all: List<Proc>): List<BrowserGroup> {
    val byPid = all.associateBy { it.pid }
    fun profileOf(p: Proc, depth: Int = 0): String {
        p.profile?.let { return it }
        val par = p.ppid?.let { byPid[it] }
        return if (par != null && depth < 4) profileOf(par, depth + 1) else "Default"
    }
    return all.filter { it.name.lowercase() in BROWSERS }.groupBy { it.name.lowercase() }.map { (exe, list) ->
        val profiles = list.groupBy { profileOf(it) }.map { (name, ps) ->
            ProfileGroup(name, ps.mapNotNull { it.title }.distinct().take(20), ps.map { it.pid }, ps.sumOf { it.ram })
        }.sortedByDescending { it.ram }
        BrowserGroup(exe, BROWSERS[exe] ?: pretty(exe), list.firstNotNullOfOrNull { it.icon }, profiles, list.sumOf { it.ram })
    }.sortedByDescending { it.ram }
}

@Composable
internal fun IconBox(icon: String?, size: Int = 40) {
    if (icon != null && icon.startsWith("data:image/svg")) {
        // The PC sends a coloured-initials tile for apps whose own icon could not be read.
        val svg = remember(icon) { runCatching { String(Base64.decode(icon.substringAfter("base64,"), Base64.DEFAULT)) }.getOrDefault("") }
        val col = Regex("fill=\"#([0-9A-Fa-f]{6})\"").find(svg)?.groupValues?.get(1)?.toLong(16)
        val letters = Regex(">([^<]{1,3})</text>").find(svg)?.groupValues?.get(1) ?: "?"
        Surface(shape = androidx.compose.foundation.shape.CircleShape, color = androidx.compose.ui.graphics.Color(0xFF000000L or (col ?: 0x888888L)), modifier = Modifier.size(size.dp)) {
            Box(contentAlignment = Alignment.Center) { Text(letters, color = androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Bold, fontSize = (size * 0.38).sp) }
        }
        return
    }
    val bmp: Bitmap? = remember(icon) {
        icon?.let { runCatching { val b = Base64.decode(it.substringAfter("base64,"), Base64.DEFAULT); BitmapFactory.decodeByteArray(b, 0, b.size) }.getOrNull() }
    }
    if (bmp != null) {
        Image(bmp.asImageBitmap(), null, Modifier.size(size.dp).clip(RoundedCornerShape(10.dp)))
    } else {
        Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.size(size.dp)) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.Window, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size((size * 0.55).dp)) }
        }
    }
}

@Composable
fun TasksTab(session: RoomSession, user: User, target: DeviceRow?, onChoose: () -> Unit) {
    if (target == null) {
        Column(Modifier.fillMaxSize().padding(16.dp)) { DeviceBar(null, onChoose) }
        return
    }
    val scope = rememberCoroutineScope()
    val rank = tierRank(user.tierLabel)
    var procs by remember { mutableStateOf<List<Proc>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf<String?>(null) }
    var seg by remember { mutableStateOf(0) } // 0 Apps, 1 Background, 2 Windows, 3 Browsers
    val showBrowsers = seg == 3
    var end by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    var tick by remember { mutableStateOf(0) }
    var query by remember { mutableStateOf("") }
    var sessionNote by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(target.id, tick) {
        loading = procs.isEmpty()
        try {
            val r = Api.rpc(session, target.id, "tasklist")
            procs = parseProcs(r); note = null
            val se = r.optJSONObject("session")
            sessionNote = if (se != null && se.optBoolean("mismatch"))
                "Window names are hidden: FileLink runs in Windows session ${se.optInt("agent")}, but the screen in front is session ${se.optInt("active")} (another Windows user). Start FileLink for that user, or switch users." else null
        } catch (e: Exception) { note = errText(e) }
        loading = false
    }
    LaunchedEffect(target.id) { while (true) { delay(12_000); tick++ } }
    // Open tabs with their site icons, and the signed-in user (Extended).
    var info by remember(target.id) { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(target.id, showBrowsers) { if (showBrowsers && rank >= 2) while (true) { runCatching { Api.rpc(session, target.id, "visuals", mapOf("kind" to "browsers")) }.onSuccess { info = it }; delay(20_000) } }

    val apps = remember(procs) { groupApps(procs) }
    val browsers = remember(procs) { groupBrowsers(procs) }
    val background = remember(procs) {
        procs.filter { it.title == null && it.name.lowercase() !in SYSTEM }
            .groupBy { it.name.lowercase() }
            .map { (_, l) -> AppGroup(l.first().name, pretty(l.first().name), l.firstNotNullOfOrNull { it.icon }, l.sumOf { it.ram }, l.map { it.pid }, emptyList()) }
            .sortedByDescending { it.ram }
    }
    val windows = remember(procs) { procs.filter { it.title != null }.sortedByDescending { it.ram } }
    val q = query.trim().lowercase()
    fun hit(vararg t: String?) = q.isEmpty() || t.any { it?.lowercase()?.contains(q) == true }
    val fApps = apps.filter { a -> hit(a.label, a.exe) || a.titles.any { hit(it) } }
    val fBackground = background.filter { hit(it.label, it.exe) }
    val fWindows = windows.filter { hit(it.title, it.name) }
    val fBrowsers = browsers.filter { b -> hit(b.label) || b.profiles.any { p -> hit(p.name) || p.tabs.any { hit(it) } } }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(1f).horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(seg == 0, { seg = 0 }, label = { Text("Apps (${apps.size})") })
                FilterChip(seg == 1, { seg = 1 }, label = { Text("Background (${background.size})") })
                FilterChip(seg == 2, { seg = 2 }, label = { Text("Windows (${windows.size})") })
                FilterChip(seg == 3, { seg = 3 }, label = { Text("Browsers (${browsers.size})") })
            }
            IconButton(onClick = { tick++ }) { Icon(Icons.Filled.Refresh, "Refresh") }
        }
        OutlinedTextField(
            query, { query = it }, singleLine = true, placeholder = { Text("Search apps, windows, tabs") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "Clear") } },
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        )
        sessionNote?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        if (loading) LoadingRow()
        note?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.error) }

        if (seg == 1 || seg == 2) {
            LazyColumn(contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (seg == 1) items(fBackground) { a ->
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(a.label, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${a.pids.size} process${if (a.pids.size == 1) "" else "es"} · ${humanSize(a.ram)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (rank >= 1) TextButton(onClick = { end = a.label to a.pids }) { Text("End task", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                } else items(fWindows) { w ->
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (rank >= 2) { IconBox(w.icon, 34); Spacer(Modifier.width(10.dp)) }
                            Column(Modifier.weight(1f)) {
                                Text(w.title ?: "", fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${pretty(w.name)} · PID ${w.pid} · ${humanSize(w.ram)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (rank >= 1) TextButton(onClick = { end = (w.title ?: w.name) to listOf(w.pid) }) { Text("Close", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        } else if (seg == 0) {
            if (rank < 1) Text("Free shows running apps. Pro can end tasks, Extended also shows app icons, tabs and profiles.", Modifier.padding(horizontal = 20.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            LazyColumn(contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(fApps) { a ->
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (rank >= 2) { IconBox(a.icon); Spacer(Modifier.width(12.dp)) }
                            Column(Modifier.weight(1f)) {
                                Text(a.label, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(a.titles.firstOrNull() ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${a.pids.size} process${if (a.pids.size == 1) "" else "es"} · ${humanSize(a.ram)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (rank >= 1) TextButton(onClick = { end = a.label to a.pids }) { Text("End task", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        } else if (rank < 2) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Lock, null, tint = MaterialTheme.colorScheme.primary)
                    Text("Browser profiles and tabs are part of Extended.", fontWeight = FontWeight.SemiBold)
                    Text("Buy Extended in Settings → Plans to see every browser, profile and tab name.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                info?.let { i ->
                    item {
                        val u = i.optJSONObject("user")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.clip(androidx.compose.foundation.shape.CircleShape)) { IconBox(u?.optString("icon")?.ifBlank { null }, 44) }
                            Spacer(Modifier.width(12.dp)); Text(u?.optString("name") ?: "", fontWeight = FontWeight.SemiBold)
                        }
                    }
                    items(browserUsers(i), key = { it.key }) { u -> BrowserUserCard(u, browsers.firstOrNull { it.exe.equals(u.exe, true) }?.icon) { hit(it) } }
                }
                if (fBrowsers.isEmpty()) item { Text("No browser is running on ${target.name}.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (info == null) items(fBrowsers) { b ->
                    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconBox(b.icon); Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(b.label, fontWeight = FontWeight.Bold)
                                    Text("${b.profiles.size} profile${if (b.profiles.size == 1) "" else "s"} · ${humanSize(b.ram)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick = { end = b.label to b.profiles.flatMap { it.pids } }) { Text("End", color = MaterialTheme.colorScheme.error) }
                            }
                            b.profiles.forEach { pr ->
                                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Filled.AccountCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text("Profile: ${pr.name}", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                                            Text("${pr.tabs.size} tab${if (pr.tabs.size == 1) "" else "s"}", style = MaterialTheme.typography.labelMedium)
                                        }
                                        pr.tabs.forEach { t ->
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                IconBox(b.icon, 18); Spacer(Modifier.width(8.dp))
                                                Text(t, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                        if (pr.tabs.isEmpty()) Text("No window titles", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    end?.let { (label, pids) ->
        AlertDialog(
            onDismissRequest = { end = null },
            title = { Text("End $label?") },
            text = { Text("Unsaved work in it on ${target.name} will be lost.") },
            confirmButton = {
                TextButton(onClick = {
                    end = null
                    scope.launch {
                        note = try {
                            Api.exec(session, target.id, pids.joinToString(" & ") { "taskkill /pid $it /f" }) { }
                            tick++; null
                        } catch (e: Exception) { errText(e) }
                    }
                }) { Text("End") }
            },
            dismissButton = { TextButton(onClick = { end = null }) { Text("Cancel") } },
        )
    }
}

private class BrowserUser(val key: String, val exe: String, val name: String, val icon: String?, val private: Boolean, val windows: Int, val tabs: List<JSONObject>)

/** The windows of each browser by the browser user they belong to. Private windows are counted, never read. */
private fun browserUsers(i: JSONObject): List<BrowserUser> {
    val ws = i.optJSONArray("windows") ?: return emptyList(); val profiles = i.optJSONObject("profiles")
    return (0 until ws.length()).map { ws.getJSONObject(it) }.groupBy { w ->
        val exe = w.optString("exe"); val known = profiles?.optJSONArray(exe)
        exe to if (w.optBoolean("private")) "private" else w.optString("profile").ifBlank { if (known?.length() == 1) known.getJSONObject(0).optString("dir") else if (known != null && known.length() > 0) "Default" else "" }
    }.map { (k, l) ->
        val (exe, dir) = k; val known = profiles?.optJSONArray(exe); val secret = dir == "private"
        val p = (0 until (known?.length() ?: 0)).map { known!!.getJSONObject(it) }.firstOrNull { it.optString("dir") == dir }
        BrowserUser("$exe|$dir", exe, if (secret) "Private windows" else p?.optString("name")?.ifBlank { null } ?: dir.ifBlank { "Browser" }, p?.optString("icon")?.ifBlank { null }, secret, l.size,
            if (secret) emptyList() else l.flatMap { w -> w.optJSONArray("tabs")?.let { t -> (0 until t.length()).map { t.getJSONObject(it) } } ?: emptyList() })
    }
}

/** One browser user: tap to see that user's open tabs with their site icons. */
@Composable
private fun BrowserUserCard(u: BrowserUser, browserIcon: String?, hit: (String) -> Boolean) {
    var open by remember(u.key) { mutableStateOf(false) }
    val turn by androidx.compose.animation.core.animateFloatAsState(if (open) 180f else 0f, label = "turn")
    Surface(onClick = { if (!u.private) open = !open }, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box {
                    if (u.icon != null) Box(Modifier.clip(androidx.compose.foundation.shape.CircleShape)) { IconBox(u.icon, 44) }
                    else Icon(if (u.private) Icons.Filled.VisibilityOff else Icons.Filled.AccountCircle, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary)
                    if (browserIcon != null) Box(Modifier.align(Alignment.BottomEnd)) { IconBox(browserIcon, 18) }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(u.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text((BROWSERS[u.exe] ?: u.exe) + if (u.private) ", ${u.windows} open, not read" else ", ${u.tabs.size} tab${if (u.tabs.size == 1) "" else "s"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (!u.private) Icon(Icons.Filled.ExpandMore, if (open) "Hide tabs" else "Show tabs", Modifier.graphicsLayer { rotationZ = turn })
            }
            androidx.compose.animation.AnimatedVisibility(open) {
                Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    u.tabs.filter { hit(it.optString("title")) }.forEach { t ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val ic = t.optString("icon")
                            if (ic.isBlank()) Icon(Icons.Filled.Language, null, Modifier.size(24.dp)) else Surface(color = androidx.compose.ui.graphics.Color.White, shape = RoundedCornerShape(6.dp)) { Box(Modifier.padding(3.dp)) { IconBox(ic, 18) } }
                            Spacer(Modifier.width(12.dp))
                            Text(t.optString("title"), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (t.optBoolean("active")) FontWeight.SemiBold else FontWeight.Normal, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

/** What is open on a PC at this moment: its apps, and each browser user with their tabs. */
@Composable
internal fun OpenNow(session: RoomSession, pc: String) {
    var apps by remember(pc) { mutableStateOf<List<AppGroup>?>(null) }
    var info by remember(pc) { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(pc) {
        while (true) {
            runCatching { groupApps(parseProcs(Api.rpc(session, pc, "tasklist"))) }.onSuccess { apps = it }.onFailure { if (apps == null) apps = emptyList() }
            runCatching { Api.rpc(session, pc, "visuals", mapOf("kind" to "browsers")) }.onSuccess { info = it } // Extended
            delay(30_000)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Open now", Modifier.padding(top = 8.dp), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
        val l = apps
        if (l == null) LoadingRow() else if (l.isEmpty()) Text("No app has a window open.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        l?.forEach { a ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBox(a.icon, 36); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(a.label, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(a.titles.firstOrNull() ?: "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(humanSize(a.ram), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val users = info?.let { browserUsers(it) }.orEmpty()
        if (users.isNotEmpty()) {
            Text("Browser users and tabs", Modifier.padding(top = 8.dp), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
            users.forEach { u -> BrowserUserCard(u, null) { true } }
        }
    }
}
