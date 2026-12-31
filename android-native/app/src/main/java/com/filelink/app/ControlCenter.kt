package com.filelink.app

import androidx.activity.compose.BackHandler
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

import kotlinx.coroutines.launch

private enum class Section(val title: String, val sub: String, val icon: ImageVector, val minRank: Int = 0) {
    Screen("Screen & mouse", "See the screen, click, slide, draw", Icons.Filled.DesktopWindows, 2),
    Cursors("Multiple cursors", "Many PCs, one by one or all at once", Icons.Filled.GridView, 2),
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
    Wake("Wake a PC", "Switch on a sleeping PC", Icons.Filled.PowerSettingsNew, 1),
    Macros("Macros", "Saved one-tap sequences", Icons.Filled.PlaylistPlay, 1),
    Agent("Agent", "Update, restart or remove FileLink", Icons.Filled.Settings, 1),
    Audit("Audit", "History of remote actions", Icons.Filled.History, 1),
}

@Composable
fun ControlCenter(session: RoomSession, user: User, store: Store, target: DeviceRow?, onChoose: () -> Unit, devices: List<DeviceRow> = emptyList(), onTarget: (DeviceRow) -> Unit = {}) {
    var section by remember { mutableStateOf<Section?>(null) }
    var extra by remember { mutableStateOf(setOf<String>()) }
    // Chosen in the list of a section that shows the screen: it opens at once, without another press.
    var openNow by remember(section) { mutableStateOf("") }
    // A PC that is off when the section opens is not of use either. One that drops out for a moment later keeps its screen.
    val wasOn = remember(section, target?.id) { target?.online == true }
    val ready = target != null && (wasOn || openNow == target.id)
    val choose: @Composable () -> Unit = { PickPc(devices, onChoose) { d -> openNow = d.id; onTarget(d) } }
    // Without a PC every section is still shown, with NoPc in its place, but nothing in it can be pressed.
    val pc = target ?: NoPc
    val team = listOf(pc) + devices.filter { target != null && it.id in extra && it.id != target.id }
    val rank = tierRank(user.tierLabel)
    // Flag an agent that is older than the newest FileLink agent, so it is easy to see it needs an update.
    var latestAgent by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { latestAgent = latestAgentVersion() }
    val agentBehind = target?.let { t -> t.online && t.version.isNotBlank() && latestAgent?.let { versionBehind(t.version, it) } == true } == true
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
                            shape = RoundedCornerShape(8.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                            modifier = Modifier.height(142.dp),
                        ) {
                            Column(Modifier.padding(16.dp).fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(44.dp)) {
                                        Box(contentAlignment = Alignment.Center) { Icon(s.icon, null, tint = MaterialTheme.colorScheme.primary) }
                                    }
                                    Spacer(Modifier.weight(1f))
                                    if (s == Section.Agent && agentBehind) AssistChip(onClick = { section = s }, label = { Text("Update", style = MaterialTheme.typography.labelSmall) }, leadingIcon = { Icon(Icons.Filled.SystemUpdate, null, Modifier.size(14.dp)) })
                                    else if (rank < s.minRank) AssistChip(onClick = { section = s }, label = { Text(planName(s.minRank), style = MaterialTheme.typography.labelSmall) },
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
                    AssistChip(onClick = onChoose, label = { Text(if (team.size > 1) "${team.size} devices" else target?.name ?: "Select PC", maxLines = 1) }, leadingIcon = { Icon(Icons.Filled.Computer, null, Modifier.size(18.dp)) })
                }
                NeedPc(target == null && rank >= sec.minRank && sec !in listOf(Section.Screen, Section.Cursors, Section.Keyboard, Section.Terminal, Section.Wake, Section.Audit), devices, onChoose, onTarget, Modifier.weight(1f)) {
                    if (rank < sec.minRank) LockedPlan(sec.title, sec.minRank) else when (sec) {
                        Section.Screen -> if (target == null || !ready) choose() else ControlTab(session, store, target, PanelMode.Cursor, openNow == target.id)
                        Section.Cursors -> ManyCursors(session, devices)
                        Section.Keyboard -> if (target == null || !ready) choose() else ControlTab(session, store, target, PanelMode.Keyboard, openNow == target.id)
                        Section.Power -> Column { MultiTargets(devices, target, extra) { extra = it }; Box(Modifier.weight(1f)) { PowerSection(session, pc, rank, team) } }
                        Section.Message -> Column { MultiTargets(devices, target, extra) { extra = it }; Box(Modifier.weight(1f)) { MessageSection(session, pc, team) } }
                        Section.Clipboard -> Column { MultiTargets(devices, target, extra) { extra = it }; Box(Modifier.weight(1f)) { ClipboardSection(session, pc, team) } }
                        Section.Audio -> AudioSection(session, pc)
                        Section.Apps -> AppsSection(session, pc)
                        Section.Terminal -> TerminalSection(session, target, user, devices, onTarget, store)
                        Section.OpenLink -> Column { MultiTargets(devices, target, extra) { extra = it }; Box(Modifier.weight(1f)) { OpenLinkSection(session, pc, team) } }
                        Section.Display -> DisplaySection(session, pc, rank)
                        Section.Info -> PcInfoSection(session, pc)
                        Section.Agent -> Column { MultiTargets(devices, target, extra) { extra = it }; Box(Modifier.weight(1f)) { AgentSection(session, pc, team) } }
                        Section.Wake -> WakeSection(session, store, devices)
                        Section.Macros -> Column { MultiTargets(devices, target, extra) { extra = it }; Box(Modifier.weight(1f)) { MacrosSection(session, store, pc, team) } }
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
        shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainer,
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("The action runs on every device you tick.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val allIds = more.filter { it.online }.map { it.id }.toSet()
                    TextButton(enabled = allIds.isNotEmpty(), onClick = { draft = if (draft.containsAll(allIds)) emptySet() else allIds }) { Text(if (allIds.isNotEmpty() && draft.containsAll(allIds)) "Clear" else "Select all") }
                }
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

/** Stands in for a PC while none is chosen. Api.call refuses its empty id, so nothing can be sent to it. */
internal val NoPc = DeviceRow(id = "", name = "the PC", platform = "windows", online = false, kind = "agent", version = "")

/**
 * A section that works on a PC. While [need] is true everything in it is shown and can be scrolled, but taps do nothing except light
 * up the line on top that says a PC must be selected.
 */
@Composable
private fun NeedPc(need: Boolean, devices: List<DeviceRow>, onChoose: () -> Unit, onTarget: (DeviceRow) -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    val on = devices.filter { it.online && it.kind != "web" }.sortedBy { it.name.lowercase() }
    var asked by remember { mutableIntStateOf(0) }
    var lit by remember { mutableStateOf(false) }
    LaunchedEffect(asked) { if (asked > 0) { lit = true; delay(450); lit = false } }
    val ground by androidx.compose.animation.animateColorAsState(if (lit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer, label = "asked")
    val ink = if (lit) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer
    Column(modifier) {
        if (need) Surface(shape = RoundedCornerShape(8.dp), color = ground, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
            Column {
            Row(Modifier.padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (on.isNotEmpty()) "Select at least one PC to use this." else "No PC is on. Switch one on, then select it to use this.", Modifier.weight(1f), color = ink, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Button(onClick = onChoose, shape = RoundedCornerShape(8.dp)) { Text(if (on.size > 3) "All PCs" else "Select PC") }
            }
            // The PCs that are on: each is one tap away.
            if (on.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 14.dp, end = 8.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                on.take(8).forEach { d ->
                    FilledTonalButton(onClick = { onTarget(d) }, shape = RoundedCornerShape(8.dp), contentPadding = PaddingValues(horizontal = 14.dp)) {
                        Icon(Icons.Filled.Circle, null, Modifier.size(10.dp), tint = Color(0xFF22C55E)); Spacer(Modifier.width(8.dp)); Text(pcTitleOf(d), maxLines = 1)
                    }
                }
            }
            }
        }
        NotNow(need, Modifier.weight(1f), { asked++ }, content)
    }
}

/** While [off], everything in it is shown and can be scrolled, but a tap does nothing except [onTap]. */
@Composable
internal fun NotNow(off: Boolean, modifier: Modifier = Modifier, onTap: () -> Unit = {}, content: @Composable () -> Unit) {
    val tapped by rememberUpdatedState(onTap)
    Box(
        modifier.alpha(if (off) 0.55f else 1f).pointerInput(off) {
            if (!off) return@pointerInput
            awaitPointerEventScope {
                var from = androidx.compose.ui.geometry.Offset.Zero
                while (true) {
                    // Before the section sees it: a finger that is lifted without having scrolled would be a tap.
                    for (c in awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).changes) {
                        if (c.changedToDown()) from = c.position
                        else if (c.changedToUp()) { if ((c.position - from).getDistance() < viewConfiguration.touchSlop) tapped(); c.consume() }
                    }
                }
            }
        },
    ) { content() }
}

@Composable
internal fun NeedDevice() {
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
                enabled = !busy, modifier = Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(8.dp),
            ) { Icon(icon, null); Spacer(Modifier.width(12.dp)); Text(label, Modifier.weight(1f)); }
        }
        OutlinedButton(onClick = { PowerUi.job = null; send("cancelShutdown", done = "Cancelled a pending shut down or restart") }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(8.dp)) {
            Icon(Icons.Filled.Cancel, null); Spacer(Modifier.width(10.dp)); Text("Cancel a pending shut down / restart")
        }
        if (rank >= 2) SchedulePowerCard(session, target, team) { note = it }
        else Card(shape = RoundedCornerShape(8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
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
    confirm?.let { (cmd, label, _) ->
        var together by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("$label $names?") },
            text = {
                Column {
                    Text(if (cmd == "logout") "The person using it will be signed out." else "Open work on ${if (team.size > 1) "them" else "it"} that is not saved is lost.")
                    if (cmd != "logout" && team.size > 1) {
                        Spacer(Modifier.height(12.dp))
                        listOf(false to ("One by one" to "In the order of the list"), true to ("All at once" to "Every PC at the same moment")).forEach { (v, t) ->
                            Row(Modifier.fillMaxWidth().clickable { together = v }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(together == v, { together = v }); Spacer(Modifier.width(6.dp))
                                Column { Text(t.first, fontWeight = FontWeight.SemiBold); Text(t.second, style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { confirm = null; if (cmd == "logout") send(cmd, emptyMap(), "$label started on $names") else startPower(POWER, session, cmd, team, together) }) { Text(label) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}
/** Goes on when the section that started it is closed. */
private val POWER = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)

private fun psQ(v: String, max: Int) = v.take(max).replace("'", "''")

@Composable
private fun MessageSection(session: RoomSession, target: DeviceRow?, team: List<DeviceRow>) {
    if (target == null) { NeedDevice(); return }
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("info") }
    var mode by remember { mutableStateOf(AlertMode.OK) }
    val question = mode != AlertMode.OK
    var yesCmd by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var answers by remember { mutableStateOf<List<String>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    val who = if (team.size > 1) "${team.size} PCs" else target.name
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(mode == AlertMode.OK, { mode = AlertMode.OK }, label = { Text("Alert") })
            FilterChip(mode == AlertMode.YESNO, { mode = AlertMode.YESNO }, label = { Text("Yes / No") })
            FilterChip(mode == AlertMode.TEXT, { mode = AlertMode.TEXT }, label = { Text("Typed answer") })
        }
        OutlinedTextField(title, { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp))
        OutlinedTextField(body, { if (it.length <= 500) body = it }, label = { Text(if (question) "Question" else "Message") }, minLines = 3, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("info" to "Info", "warning" to "Warning", "error" to "Error").forEach { (k, l) ->
                FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(l) })
            }
        }
        if (mode == AlertMode.YESNO) OutlinedTextField(yesCmd, { yesCmd = it }, label = { Text("If Yes, run this command (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp))
        Button(
            enabled = !busy && body.isNotBlank(), modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(8.dp),
            onClick = {
                scope.launch {
                    busy = true; answers = emptyList(); note = null
                    val t = title.ifBlank { if (question) "Confirmation" else "Message" }
                    try {
                        if (question) {
                            note = "Waiting for the answer on $who…"
                            val out = mutableListOf<String>()
                            team.forEach { d ->
                                val ans = try { Api.showOnPc(session, d.id, t, body, kind, mode, yesCmd) } catch (e: Exception) { "failed (${errText(e)})" }
                                out.add("${d.name}: ${if (mode == AlertMode.TEXT && ans.isBlank()) "closed without typing" else ans}")
                            }
                            answers = out; note = null
                        } else {
                            val done = mutableListOf<String>()
                            team.forEach { d ->
                                try { Api.showOnPc(session, d.id, t, body, kind, AlertMode.OK); done.add(d.name) }
                                catch (e: Exception) {
                                    // Fall back to the agent's own alert (older PCs may not run the direct way).
                                    if (e is ApiException && e.status == 503) throw e
                                    Api.control(session, d.id, "alert", mapOf("title" to t, "content" to body, "kind" to kind)); done.add(d.name)
                                }
                            }
                            note = "Shown on ${done.joinToString()}"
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
private fun ClipboardSection(session: RoomSession, target: DeviceRow?, team: List<DeviceRow> = listOfNotNull(target)) {
    if (target == null) { NeedDevice(); return }
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Put text straight into the clipboard of ${target.name}, then paste it there with Ctrl+V.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(text, { text = it }, label = { Text("Text") }, minLines = 4, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp))
        Button(
            enabled = !busy && text.isNotEmpty(), modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(8.dp),
            onClick = {
                scope.launch {
                    busy = true
                    val bad = mutableListOf<String>()
                    team.forEach { d -> try { Api.rpc(session, d.id, "clipboardWrite", mapOf("text" to text)) } catch (e: Exception) { bad.add("${d.name}: ${if (e is ApiException) e.message else "no connection"}") } }
                    note = if (bad.isEmpty()) "Copied to ${if (team.size > 1) "${team.size} PCs" else target.name}" else bad.joinToString("\n")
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
            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().clickable { toPhone(s) }) {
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
        if (target === NoPc) { loading = false; note = "The open apps of the PC are listed here."; return }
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
                    shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainer,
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


