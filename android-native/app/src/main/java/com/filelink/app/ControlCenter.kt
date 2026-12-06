package com.filelink.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items as listItems
import kotlinx.coroutines.delay
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

import kotlinx.coroutines.launch

private enum class Section(val title: String, val sub: String, val icon: ImageVector, val minRank: Int = 0) {
    Screen("Screen & mouse", "See the screen, click, slide, draw", Icons.Filled.DesktopWindows, 2),
    Keyboard("Keyboard", "Type into an app, press keys", Icons.Filled.Keyboard, 2),
    Power("Power", "Lock, sleep, restart, shut down", Icons.Filled.PowerSettingsNew, 1),
    Message("Message", "Pop up a note on the PC", Icons.Filled.Chat, 1),
    Clipboard("Clipboard", "Send text to the PC's clipboard", Icons.Filled.ContentPaste, 0),
    Audio("Audio", "Listen to the PC, speak through it", Icons.Filled.Mic, 1),
    Apps("Apps", "Bring an open app to the front", Icons.Filled.Apps, 0),
    Terminal("Terminal", "Run commands on the PC", Icons.Filled.Terminal, 0),
    OpenLink("Open file / link", "Open a web address, file or program", Icons.Filled.OpenInBrowser, 1),
    Display("Display", "Capture the screen or camera", Icons.Filled.MonitorHeart, 1),
    Info("PC info", "System details of the PC", Icons.Filled.Info, 0),
    Agent("Agent", "Update, restart or remove FileLink", Icons.Filled.Settings, 1),
    Audit("Audit", "History of remote actions", Icons.Filled.History, 1),
}

@Composable
fun ControlCenter(session: RoomSession, user: User, store: Store, target: DeviceRow?, onChoose: () -> Unit, devices: List<DeviceRow> = emptyList(), onTarget: (DeviceRow) -> Unit = {}) {
    var section by remember { mutableStateOf<Section?>(null) }
    var extra by remember { mutableStateOf(setOf<String>()) }
    val team = listOfNotNull(target) + devices.filter { it.id in extra && it.id != target?.id }
    val rank = tierRank(user.tierLabel)
    BackHandler(enabled = section != null) { section = null }

    AnimatedSwitch(section) { sec ->
        if (sec == null) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                DeviceBar(target, onChoose)
                Spacer(Modifier.height(14.dp))
                LazyVerticalGrid(
                    columns = GridCells.Fixed(2), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp),
                ) {
                    items(Section.values().toList()) { s ->
                        Card(
                            onClick = { section = s },
                            shape = RoundedCornerShape(22.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                            modifier = Modifier.height(142.dp),
                        ) {
                            Column(Modifier.padding(16.dp).fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(44.dp)) {
                                        Box(contentAlignment = Alignment.Center) { Icon(s.icon, null, tint = MaterialTheme.colorScheme.primary) }
                                    }
                                    Spacer(Modifier.weight(1f))
                                    if (rank < s.minRank) AssistChip(onClick = { section = s }, label = { Text(planName(s.minRank), style = MaterialTheme.typography.labelSmall) },
                                        leadingIcon = { Icon(Icons.Filled.Lock, null, Modifier.size(14.dp)) })
                                }
                                Column {
                                    Text(s.title, fontWeight = FontWeight.SemiBold)
                                    Text(s.sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { section = null }) { Icon(Icons.Filled.ArrowBack, "Control Center") }
                    Icon(sec.icon, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Text(sec.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    AssistChip(onClick = onChoose, label = { Text(if (team.size > 1) "${team.size} devices" else target?.name ?: "Choose device", maxLines = 1) }, leadingIcon = { Icon(Icons.Filled.Computer, null, Modifier.size(18.dp)) })
                }
                Box(Modifier.weight(1f)) {
                    if (rank < sec.minRank) LockedPlan(sec.title, sec.minRank) else when (sec) {
                        Section.Screen -> ControlTab(session, store, target, PanelMode.Cursor)
                        Section.Keyboard -> ControlTab(session, store, target, PanelMode.Keyboard)
                        Section.Power -> Column { MultiTargets(devices, target, extra) { extra = it }; Box(Modifier.weight(1f)) { PowerSection(session, target, rank, team) } }
                        Section.Message -> Column { MultiTargets(devices, target, extra) { extra = it }; Box(Modifier.weight(1f)) { MessageSection(session, target, team) } }
                        Section.Clipboard -> ClipboardSection(session, target)
                        Section.Audio -> AudioSection(session, target)
                        Section.Apps -> AppsSection(session, target)
                        Section.Terminal -> TerminalSection(session, target, user, devices, onTarget, store)
                        Section.OpenLink -> if (target == null) NeedDevice() else Column { MultiTargets(devices, target, extra) { extra = it }; Box(Modifier.weight(1f)) { OpenLinkSection(session, target, team) } }
                        Section.Display -> if (target == null) NeedDevice() else DisplaySection(session, target, rank)
                        Section.Info -> if (target == null) NeedDevice() else PcInfoSection(session, target)
                        Section.Agent -> if (target == null) NeedDevice() else AgentSection(session, target)
                        Section.Audit -> AuditSection(session)
                    }
                }
            }
        }
    }
}

@Composable
private fun <T> AnimatedSwitch(state: T, content: @Composable (T) -> Unit) {
    androidx.compose.animation.AnimatedContent(
        targetState = state,
        transitionSpec = {
            val forward = targetState != null
            (androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(240)) { if (forward) it / 4 else -it / 4 } +
                androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(240))) togetherWith
                (androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(180)) { if (forward) -it / 4 else it / 4 } +
                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140)))
        },
        label = "sections",
    ) { content(it) }
}

@Composable
fun DeviceBar(target: DeviceRow?, onChoose: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().clickable { onChoose() },
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Computer, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(target?.name ?: "Choose a device", fontWeight = FontWeight.SemiBold)
                Text(
                    if (target == null) "Tap to pick the PC you want to control" else "Controlling this device · tap to change",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(Icons.Filled.UnfoldMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Pick more PCs to run the same action on at once (the device chosen at the top is always included). */
@Composable
fun MultiTargets(devices: List<DeviceRow>, target: DeviceRow?, picked: Set<String>, onChange: (Set<String>) -> Unit) {
    val more = devices.filter { it.kind != "web" && it.id != target?.id }.sortedByDescending { it.online }
    if (target == null) return
    var open by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(picked) }
    Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { draft = picked; open = true }) {
            Icon(Icons.Filled.Devices, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
            Text(if (picked.isEmpty()) "Select more devices" else "${picked.size + 1} devices selected")
        }
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Select devices") },
        text = {
            Column {
                Text("Pick two or more. The action runs on every device you tick.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    item {
                        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(true, null, enabled = false); Spacer(Modifier.width(8.dp)); Text("${pcTitleOf(target)} (current)")
                        }
                    }
                    if (more.isEmpty()) item { Text("No other devices in this room yet.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    listItems(more) { d ->
                        val on = d.id in draft
                        Row(Modifier.fillMaxWidth().clickable(enabled = d.online) { draft = if (on) draft - d.id else draft + d.id }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(on, { draft = if (on) draft - d.id else draft + d.id }, enabled = d.online); Spacer(Modifier.width(8.dp))
                            Text(pcTitleOf(d).let { if (userOf(d) != null) "$it · ${userOf(d)}" else it } + if (d.online) "" else "  (offline)", maxLines = 1,
                                color = if (d.online) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { onChange(draft); open = false }) { Text("Select${if (draft.isNotEmpty()) " (${draft.size + 1})" else ""}") } },
        dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
    )
}

@Composable
private fun NeedDevice() {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text("Choose a device first (the computer button at the top).", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PowerSection(session: RoomSession, target: DeviceRow?, rank: Int, team: List<DeviceRow>) {
    if (target == null) { NeedDevice(); return }
    val scope = rememberCoroutineScope()
    var note by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<Triple<String, String, ImageVector>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf<String?>(null) }
    var failMsg by remember { mutableStateOf<String?>(null) }
    var fuse by remember { mutableStateOf<Pair<String, Long>?>(null) } // label and the moment the PC acts
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(fuse) { while (fuse != null) { nowMs = System.currentTimeMillis(); if (nowMs > fuse!!.second) fuse = null; delay(250) } }
    val names = if (team.size > 1) "${team.size} PCs" else target.name
    fun send(cmd: String, extra: Map<String, Any?> = emptyMap(), done: String) {
        scope.launch {
            busy = true
            var failed: String? = null
            team.forEach { d -> try { Api.control(session, d.id, cmd, extra) } catch (e: Exception) { failed = (if (e is ApiException) e.message else "No connection.") ?: "Failed" } }
            note = failed ?: done
            busy = false
        }
    }
    val items = listOf(
        Triple("lock", "Lock", Icons.Filled.Lock), Triple("sleep", "Sleep", Icons.Filled.Bedtime),
        Triple("logout", "Log out", Icons.Filled.Logout), Triple("restart", "Restart", Icons.Filled.RestartAlt),
        Triple("shutdown", "Shut down", Icons.Filled.PowerSettingsNew),
    )
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (busy) LoadingRow()
        items.forEach { (cmd, label, icon) ->
            FilledTonalButton(
                onClick = { if (cmd == "restart" || cmd == "shutdown" || cmd == "logout") confirm = Triple(cmd, label, icon) else send(cmd, done = "$label sent to $names") },
                enabled = !busy, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(18.dp),
            ) { Icon(icon, null); Spacer(Modifier.width(12.dp)); Text(label, Modifier.weight(1f)); }
        }
        OutlinedButton(onClick = { PowerUi.banner = null; send("cancelShutdown", done = "Cancelled a pending shut down or restart") }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(18.dp)) {
            Icon(Icons.Filled.Cancel, null); Spacer(Modifier.width(10.dp)); Text("Cancel a pending shut down / restart")
        }
        if (rank >= 2) SchedulePowerCard(session, target, team) { note = it }
        else Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Filled.Lock, null, tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(10.dp)); Text("Schedule is part of Extended", fontWeight = FontWeight.SemiBold) }
                listOf("Pick a time to shut down or restart, 12 or 24 hour", "See the time remaining and cancel before it happens", "Schedule two or more PCs together", "A countdown banner shows on any screen when the time comes").forEach { f ->
                    Row { Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(f, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                UpgradeButton("Upgrade to Extended")
            }
        }
        note?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }
    sending?.let { what ->
        AlertDialog(onDismissRequest = {}, title = { Text("Sending…") }, confirmButton = {},
            text = { Row(verticalAlignment = Alignment.CenterVertically) { ClaudeSpinner(Modifier.size(28.dp)); Spacer(Modifier.width(16.dp)); Text(what) } })
    }
    failMsg?.let { m ->
        AlertDialog(
            onDismissRequest = { failMsg = null },
            icon = { Icon(Icons.Filled.ErrorOutline, null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Failed") }, text = { Text(m) },
            confirmButton = { TextButton(onClick = { failMsg = null }) { Text("OK") } },
        )
    }
    confirm?.let { (cmd, label, _) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("$label $names?") },
            text = { Text(if (cmd == "logout") "The person using it will be signed out." else "It starts in 5 seconds, and a Cancel button stays on screen until then.") },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    if (cmd == "logout") send(cmd, emptyMap(), "$label started on $names")
                    else scope.launch {
                        sending = "$label $names"
                        val ok = mutableListOf<DeviceRow>(); val bad = mutableListOf<String>()
                        team.forEach { d ->
                            try { Api.control(session, d.id, cmd, mapOf("seconds" to 5)); ok.add(d) }
                            catch (e: Exception) { bad.add("${d.name}: ${if (e is ApiException) e.message ?: "failed" else "no connection"}") }
                        }
                        sending = null
                        if (bad.isNotEmpty()) failMsg = bad.joinToString("\n")
                        if (ok.isNotEmpty()) {
                            val s0 = System.currentTimeMillis()
                            PowerUi.banner = PowerBannerState(cmd, ok.size, if (ok.size > 1) "${ok.size} PCs" else ok.first().name, s0, s0 + 5_000, onCancel = { scope.launch { ok.forEach { runCatching { Api.control(session, it.id, "cancelShutdown") } } } })
                        }
                    }
                }) { Text(label) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

private fun psQ(v: String, max: Int) = v.take(max).replace("'", "''")

/** PowerShell command that shows an always-on-top message box (OK, or Yes/No) and prints RESULT:Yes / RESULT:No. */
private fun msgBoxCommand(title: String, content: String, kind: String, question: Boolean, yesCommand: String): String {
    val icon = when (kind) { "error" -> 0x10; "warning" -> 0x30; else -> 0x40 }
    val flags = icon or (if (question) 4 else 0) or 0x10000 or 0x40000
    val script = """
Add-Type -TypeDefinition 'using System; using System.Runtime.InteropServices; public class FLMsg { [DllImport("user32.dll", CharSet=CharSet.Unicode)] public static extern int MessageBoxW(IntPtr h, string text, string caption, uint type); }'
${'$'}r = [FLMsg]::MessageBoxW([IntPtr]::Zero, '${psQ(content, 2000)}', '${psQ(title, 120)}', $flags)
${'$'}ans = if (${'$'}r -eq 6) { 'Yes' } elseif (${'$'}r -eq 7) { 'No' } else { 'OK' }
${if (question && yesCommand.isNotBlank()) "if (${'$'}ans -eq 'Yes') { Invoke-Expression '${psQ(yesCommand.trim(), 4000)}' }" else ""}
Write-Output ('RESULT:' + ${'$'}ans)
"""
    val b64 = android.util.Base64.encodeToString(script.toByteArray(Charsets.UTF_16LE), android.util.Base64.NO_WRAP)
    return "powershell -NoProfile -NonInteractive -ExecutionPolicy Bypass -EncodedCommand $b64"
}

@Composable
private fun MessageSection(session: RoomSession, target: DeviceRow?, team: List<DeviceRow>) {
    if (target == null) { NeedDevice(); return }
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("info") }
    var question by remember { mutableStateOf(false) }
    var yesCmd by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var answers by remember { mutableStateOf<List<String>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    val who = if (team.size > 1) "${team.size} PCs" else target.name
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!question, { question = false }, label = { Text("Alert (OK)") })
            FilterChip(question, { question = true }, label = { Text("Question (Yes / No)") })
        }
        OutlinedTextField(title, { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
        OutlinedTextField(body, { body = it }, label = { Text(if (question) "Question" else "Message") }, minLines = 3, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("info" to "Info", "warning" to "Warning", "error" to "Error").forEach { (k, l) ->
                FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(l) })
            }
        }
        if (question) OutlinedTextField(yesCmd, { yesCmd = it }, label = { Text("If Yes, run this command (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
        Button(
            enabled = !busy && body.isNotBlank(), modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(26.dp),
            onClick = {
                scope.launch {
                    busy = true; answers = emptyList(); note = null
                    val t = title.ifBlank { if (question) "Confirmation" else "Message" }
                    try {
                        if (question) {
                            note = "Waiting for the answer on $who…"
                            val out = mutableListOf<String>()
                            team.forEach { d ->
                                val buf = StringBuilder()
                                Api.exec(session, d.id, msgBoxCommand(t, body, kind, true, yesCmd)) { buf.append(it).append('\n') }
                                val m = Regex("RESULT:(\\w+)").find(buf.toString())
                                out.add("${d.name}: ${m?.groupValues?.get(1) ?: "no answer"}")
                            }
                            answers = out; note = null
                        } else {
                            team.forEach { d ->
                                try { Api.control(session, d.id, "alert", mapOf("title" to t, "content" to body, "kind" to kind)) }
                                catch (e: Exception) {
                                    // The background agent could not show it (other Windows session): show it the direct way.
                                    if (e is ApiException && e.status == 503) throw e
                                    Api.exec(session, d.id, msgBoxCommand(t, body, kind, false, "")) { }
                                }
                            }
                            note = "Shown on $who"
                        }
                    } catch (e: Exception) { note = errText(e) }
                    busy = false
                }
            },
        ) { Icon(if (question) Icons.Filled.HelpOutline else Icons.Filled.Send, null); Spacer(Modifier.width(8.dp)); Text(if (question) "Ask $who" else "Show on $who") }
        if (busy) LoadingRow()
        answers.forEach { Text(it, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium) }
        note?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }
}

@Composable
private fun ClipboardSection(session: RoomSession, target: DeviceRow?) {
    if (target == null) { NeedDevice(); return }
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Put text straight into the clipboard of ${target.name}, then paste it there with Ctrl+V.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(text, { text = it }, label = { Text("Text") }, minLines = 4, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
        Button(
            enabled = !busy && text.isNotEmpty(), modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(26.dp),
            onClick = {
                scope.launch {
                    busy = true
                    note = try { Api.rpc(session, target.id, "clipboardWrite", mapOf("text" to text)); "Copied to ${target.name}" }
                    catch (e: Exception) { if (e is ApiException) e.message else "No connection." }
                    busy = false
                }
            },
        ) { Icon(Icons.Filled.ContentPaste, null); Spacer(Modifier.width(8.dp)); Text("Send to clipboard") }
        HorizontalDivider()
        val ctx = androidx.compose.ui.platform.LocalContext.current
        var history by remember { mutableStateOf<List<Pair<Long, String>>?>(null) }
        fun toPhone(s: String) {
            (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("FileLink", s))
            note = "Copied to this phone"
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Clipboard history of ${target.name}", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            TextButton(enabled = !busy, onClick = {
                scope.launch {
                    busy = true
                    try {
                        val a = Api.rpc(session, target.id, "clipboardHistory").optJSONArray("entries") ?: org.json.JSONArray()
                        history = (0 until a.length()).map { a.getJSONObject(it).let { o -> o.optLong("ts") to o.optString("text") } }
                        note = null
                    } catch (e: Exception) { note = if (e is ApiException) e.message else "No connection." }
                    busy = false
                }
            }) { Icon(Icons.Filled.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Pull") }
        }
        if (history?.isEmpty() == true) Text("The PC has not copied anything yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        history?.forEach { (ts, s) ->
            Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().clickable { toPhone(s) }) {
                Column(Modifier.padding(12.dp)) {
                    Text(s, maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text(java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ts)) + " · tap to copy to this phone", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        note?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }
}

@Composable
private fun AppsSection(session: RoomSession, target: DeviceRow?) {
    if (target == null) { NeedDevice(); return }
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<AppWindow>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var note by remember { mutableStateOf<String?>(null) }
    fun load() {
        scope.launch {
            loading = true
            try { apps = Api.typeTargets(session, target.id); note = null } catch (e: Exception) { note = if (e is ApiException) e.message else "No connection." }
            loading = false
        }
    }
    LaunchedEffect(target.id) { load() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Open apps on ${target.name}", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton(onClick = { load() }) { Icon(Icons.Filled.Refresh, "Refresh") }
        }
        if (loading) LoadingRow()
        note?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.primary) }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            apps.forEach { a ->
                Surface(
                    shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().clickable {
                        scope.launch {
                            note = try { Api.control(session, target.id, "focusApp", mapOf("pid" to a.pid)); "${a.label} is now in front" }
                            catch (e: Exception) { if (e is ApiException) e.message else "No connection." }
                        }
                    },
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.OpenInNew, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(a.label, fontWeight = FontWeight.Medium)
                            Text(a.title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}


@Composable
private fun AudioSection(session: RoomSession, target: DeviceRow?) {
    if (target == null) { NeedDevice(); return }
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var text by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var listening by remember { mutableStateOf(false) }

    LaunchedEffect(listening, target.id) {
        // Listening = record 2 seconds on the PC, play it here, repeat.
        while (listening) {
            try {
                val r = Api.rpc(session, target.id, "micRecord", mapOf("seconds" to 2))
                val wav = r.optString("wav")
                if (wav.isNotBlank()) {
                    val f = java.io.File(ctx.cacheDir, "pc-listen.wav")
                    f.writeBytes(android.util.Base64.decode(wav, android.util.Base64.DEFAULT))
                    val done = kotlinx.coroutines.CompletableDeferred<Unit>()
                    val mp = android.media.MediaPlayer()
                    mp.setDataSource(f.absolutePath); mp.setOnCompletionListener { done.complete(Unit) }; mp.setOnErrorListener { _, _, _ -> done.complete(Unit); true }
                    mp.prepare(); mp.start()
                    try { done.await() } finally { mp.release() }
                } else { note = "⚠ " + r.optString("error").ifBlank { "The PC sent no sound. Is a microphone connected and allowed in Windows privacy settings?" }; listening = false }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { note = "⚠ " + (if (e is ApiException) e.message else "No connection."); listening = false }
        }
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        note?.let { Text(it, color = if (it.startsWith("⚠")) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium) }
        Text("Listen", fontWeight = FontWeight.SemiBold)
        Text("Hear what the microphone of ${target.name} picks up, in short pieces.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(26.dp), onClick = { note = null; listening = !listening }) {
            Icon(if (listening) Icons.Filled.Stop else Icons.Filled.Hearing, null); Spacer(Modifier.width(8.dp)); Text(if (listening) "Stop listening" else "Listen to PC")
        }
        if (listening) LoadingRow()
        HorizontalDivider()
        Text("Speak on the PC", fontWeight = FontWeight.SemiBold)
        OutlinedTextField(text, { text = it }, label = { Text("What should the PC say?") }, minLines = 3, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
        Button(
            enabled = !busy && text.isNotBlank(), modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(26.dp),
            onClick = {
                scope.launch {
                    busy = true
                    note = try {
                        val r = Api.rpc(session, target.id, "speak", mapOf("text" to text.trim()))
                        val er = r.optString("error"); if (er.isNotBlank()) throw ApiException(er, 500)
                        "Spoken on ${target.name}"
                    } catch (e: Exception) { "⚠ " + (if (e is ApiException) e.message else "No connection.") }
                    busy = false
                }
            },
        ) { Icon(Icons.Filled.RecordVoiceOver, null); Spacer(Modifier.width(8.dp)); Text("Speak") }
        if (busy) LoadingRow()
    }
}
