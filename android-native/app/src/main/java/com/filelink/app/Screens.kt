package com.filelink.app

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

private fun msg(e: Throwable): String = when (e) {
    is ApiException -> e.message ?: "Something went wrong"
    else -> "No connection. Check your internet and try again."
}

@Composable
fun OfflineBanner(show: Boolean) {
    if (!show) return
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CloudOff, null, tint = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.width(10.dp))
            Text(
                "You are offline. Showing what was saved on this phone.",
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

// ───────────────────────── Sign in ─────────────────────────

@Composable
fun LoginScreen(onDone: (User) -> Unit) {
    val scope = rememberCoroutineScope()
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var recovery by remember { mutableStateOf<Pair<User, String>?>(null) }
    var forgot by remember { mutableStateOf(false) }
    var rCode by remember { mutableStateOf("") }
    var rPass by remember { mutableStateOf("") }
    var rBusy by remember { mutableStateOf(false) }
    var rErr by remember { mutableStateOf<String?>(null) }
    var ageOk by remember { mutableStateOf(false) }
    var legal by remember { mutableStateOf<String?>(null) }
    var joined by remember { mutableStateOf(false) }
    // Signed in: the entrance plays backwards, then the rooms open.
    val leave = remember { androidx.compose.animation.core.Animatable(0f) }
    fun finish(u: User) {
        joined = true
        scope.launch { leave.animateTo(1f, androidx.compose.animation.core.tween(750, easing = androidx.compose.animation.core.FastOutLinearInEasing)); onDone(u) }
    }

    legal?.let { LegalOverlay(it) { legal = null }; return }
    StageBackground { Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().verticalScroll(rememberScrollState())) {
        EveningRoom {
            ConnectStory(joined, Modifier.fillMaxWidth().padding(start = 28.dp, end = 28.dp, top = 28.dp, bottom = 16.dp).scale(1f + 1.6f * leave.value))
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 24.dp).switchOn { 1f - leave.value }) {
        Row(verticalAlignment = Alignment.CenterVertically) { FileLinkLogo(36.dp); Spacer(Modifier.width(12.dp)); Text("FileLink", fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.7).sp) }
        Spacer(Modifier.height(22.dp))
        Text(if (creating) "Create an account" else "Log in", fontSize = 40.sp, lineHeight = 42.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1.3).sp)
        Text(if (creating) "One account for all your PCs." else "Your PCs are one step away.", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(20.dp))
        OutlinedTextField(
            value = username, onValueChange = { username = it.trim() }, singleLine = true,
            label = { Text("Username") }, modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(8.dp),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = password, onValueChange = { password = it }, singleLine = true,
            label = { Text("Password") }, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            shape = RoundedCornerShape(8.dp),
        )
        error?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(20.dp))
        if (creating) Row(Modifier.fillMaxWidth().clickable { ageOk = !ageOk }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(ageOk, { ageOk = it })
            Text("I am 13 or older and agree to the Terms of Service and Privacy Policy, linked below.", style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(6.dp))
        BigButton(
            if (busy) (if (creating) "Creating your account" else "Logging in") else if (creating) "Create account" else "Log in",
            busy = busy || joined,
            enabled = username.isNotEmpty() && password.length >= 6 && (!creating || ageOk),
            onClick = {
                busy = true; error = null
                scope.launch {
                    try {
                        if (creating) recovery = Api.signup(username, password)
                        else finish(Api.login(username, password))
                    } catch (e: Exception) {
                        error = msg(e)
                    }
                    busy = false
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        TextButton(onClick = { creating = !creating; error = null }) {
            Text(if (creating) "I already have an account" else "No account yet? Create one")
        }
        if (!creating) TextButton(onClick = { forgot = true; rErr = null; rCode = ""; rPass = "" }) { Text("Forgot password?") }
        LegalRow { legal = it }
        }
    } }

    if (forgot) AlertDialog(
        onDismissRequest = { if (!rBusy) forgot = false },
        title = { Text("Reset password") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Enter your username (above), the recovery code you saved at sign-up and a new password.", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(rCode, { rCode = it.trim() }, singleLine = true, label = { Text("Recovery code") })
                OutlinedTextField(rPass, { rPass = it }, singleLine = true, label = { Text("New password") }, visualTransformation = PasswordVisualTransformation())
                if (rBusy) LoadingRow()
                rErr?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = !rBusy && username.isNotEmpty() && rCode.isNotEmpty() && rPass.length >= 6, onClick = {
                rBusy = true; rErr = null
                scope.launch {
                    try { recovery = Api.recover(username, rCode, rPass); forgot = false } catch (e: Exception) { rErr = msg(e) }
                    rBusy = false
                }
            }) { Text("Reset") }
        },
        dismissButton = { TextButton(enabled = !rBusy, onClick = { forgot = false }) { Text("Cancel") } },
    )
    recovery?.let { (u, code) ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Save your recovery code") },
            text = {
                Column {
                    Text("This code resets your password if you forget it. It is shown only once.")
                    Spacer(Modifier.height(12.dp))
                    Text(code, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
            },
            confirmButton = { TextButton(onClick = { recovery = null; finish(u) }) { Text("I saved it") } },
        )
    }
}

// ───────────────────────── Rooms ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomsScreen(user: User, store: Store, onEnter: (RoomSession) -> Unit, onLogout: () -> Unit, onTheme: () -> Unit, onUser: (User) -> Unit) {
    var settings by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var rooms by remember { mutableStateOf(cachedJson(store, "rooms")?.let { Api.roomsFrom(it) } ?: emptyList()) }
    var offline by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var busyCode by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var joinOpen by remember { mutableStateOf(false) }
    var createOpen by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newPrivate by remember { mutableStateOf(true) }
    var created by remember { mutableStateOf<Pair<String, String>?>(null) }
    var code by remember { mutableStateOf("") }

    fun refresh() {
        scope.launch {
            loading = true
            try {
                val j = Api.call("myRooms", user = user)
                cacheJson(store, "rooms", j)
                rooms = Api.roomsFrom(j)
                offline = false
            } catch (e: ApiException) {
                error = msg(e)
            } catch (e: Exception) {
                offline = true
            }
            loading = false
        }
    }

    var entering by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun enter(c: String) {
        entering = scope.launch {
            busyCode = c; error = null; working = "Joining room…"
            try {
                onEnter(Api.enterRoom(c, user, store))
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                error = msg(e)
            }
            busyCode = null; working = null
        }
    }
    LaunchedEffect(Unit) { refresh() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Your rooms", fontWeight = FontWeight.ExtraBold, fontSize = 28.sp, letterSpacing = (-0.9).sp) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                actions = {
                    IconButton(onClick = { refresh() }) { Icon(Icons.Filled.Refresh, "Refresh") }
                    IconButton(onClick = { joinOpen = true }) { Icon(Icons.Filled.Login, "Join with code") }
                    IconButton(onClick = { settings = true }) { Icon(Icons.Filled.Settings, "Settings") }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { newName = ""; createOpen = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("Create room") },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            OfflineBanner(offline)
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            }
            if (loading && rooms.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { ClaudeSpinner() }
            } else if (rooms.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.MeetingRoom, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                    Text("No rooms yet", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Create a room on the FileLink website, or join one with its code.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                LazyColumn(contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 100.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(rooms) { r ->
                        Card(
                            onClick = { enter(r.code) },
                            shape = RoundedCornerShape(8.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        ) {
                            Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                                DeviceFace("${r.online}", r.online > 0, 48.dp)
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(r.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${r.online} of ${r.devices} devices are on",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (busyCode == r.code) ClaudeSpinner(Modifier.size(22.dp), strokeWidth = 2.dp)
                                else Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }

    if (settings) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            SettingsScreen(user, store, rooms, onClose = { settings = false }, onLogout = { settings = false; onLogout() }, onTheme = onTheme, onUser = onUser, onRoomsChanged = { refresh() })
        }
    }

    if (createOpen) {
        AlertDialog(
            onDismissRequest = { createOpen = false },
            title = { Text("Create a room") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(newName, { newName = it.take(80) }, singleLine = true, label = { Text("Room name") }, shape = RoundedCornerShape(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(newPrivate, { newPrivate = true }, label = { Text("Private") }, leadingIcon = { Icon(Icons.Filled.Lock, null, Modifier.size(18.dp)) })
                        FilterChip(!newPrivate, { newPrivate = false }, label = { Text("Public") }, leadingIcon = { Icon(Icons.Filled.Public, null, Modifier.size(18.dp)) })
                    }
                    Text(if (newPrivate) "Only your account can open it." else "Anyone with the room code can join.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    createOpen = false
                    scope.launch {
                        working = "Creating room…"
                        try {
                            val j = Api.call("createRoom", mapOf("name" to newName.trim().ifBlank { "My room" }, "visibility" to if (newPrivate) "private" else "public"), user = user)
                            val r = j.getJSONObject("room")
                            created = r.optString("name") to r.optString("code")
                            refresh()
                        } catch (e: Exception) { error = msg(e) }
                        working = null
                    }
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { createOpen = false }) { Text("Cancel") } },
        )
    }
    working?.let { BusyDialog(it) { entering?.cancel(); entering = null; busyCode = null; working = null } }
    created?.let { (n, c) ->
        AlertDialog(
            onDismissRequest = { created = null },
            title = { Text("$n is ready") },
            text = { Text("Room code: $c\n\nUse this code to connect a PC or share the room.") },
            confirmButton = { TextButton(onClick = { created = null; enter(c) }) { Text("Open room") } },
            dismissButton = { TextButton(onClick = { created = null }) { Text("Later") } },
        )
    }

    if (joinOpen) {
        AlertDialog(
            onDismissRequest = { joinOpen = false },
            title = { Text("Join a room") },
            text = {
                OutlinedTextField(
                    value = code, onValueChange = { code = roomCodeOf(it) }, singleLine = true,
                    label = { Text("Room code or link") }, shape = RoundedCornerShape(8.dp),
                )
            },
            confirmButton = {
                TextButton(enabled = code.length >= 4, onClick = { joinOpen = false; enter(code) }) { Text("Join") }
            },
            dismissButton = { TextButton(onClick = { joinOpen = false }) { Text("Cancel") } },
        )
    }
}

/** A room code as it is typed, or the code out of a pasted room link (…/j/ABC123). */
internal fun roomCodeOf(text: String): String =
    (Regex("(?:/j/|[?&]code=)([A-Za-z0-9]{4,12})").find(text)?.groupValues?.get(1) ?: text).trim().uppercase()

// ───────────────────────── Inside a room ─────────────────────────

private enum class Tab(val label: String, val icon: ImageVector) {
    Wall("PCs", Icons.Filled.Monitor),
    Files("Files", Icons.Filled.Folder),
    Control("Control", Icons.Filled.Mouse),
    Ai("Ask AI", OwnIcons.Ai),
    Tasks("Tasks", Icons.Filled.Checklist),
}

/** Everything in one place: the tools as tiles, then the pages, then the AI chats. */
@Composable
private fun RoomMenu(
    user: User, tab: Tab, recents: List<org.json.JSONObject>, close: () -> Unit, onTab: (Tab) -> Unit, onPage: (String) -> Unit,
    onRooms: () -> Unit, onChat: (String) -> Unit, onNewChat: () -> Unit, onLogout: () -> Unit,
) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    var query by remember { mutableStateOf("") }

    @Composable
    fun RowScope.Tile(icon: ImageVector, label: String, on: Boolean = false, action: () -> Unit) {
        Column(
            Modifier.weight(1f).height(98.dp).clip(RoundedCornerShape(14.dp)).background(if (on) MaterialTheme.colorScheme.primary else if (MaterialTheme.colorScheme.background == Color.Black) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.background)
                .clickable(onClick = action).padding(horizontal = 10.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            val c = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
            IconSpot(icon, 38.dp, if (on) Color.White.copy(alpha = 0.22f) else MaterialTheme.colorScheme.primaryContainer, if (on) c else MaterialTheme.colorScheme.primary)
            Text(label, color = c, fontWeight = FontWeight.Bold, fontSize = if (label.split(" ").any { it.length > 9 }) 12.sp else 14.sp, lineHeight = 17.sp, letterSpacing = (-0.3).sp, maxLines = 2)
        }
    }

    @Composable
    fun Line(icon: ImageVector, label: String, color: Color = Color.Unspecified, action: () -> Unit) {
        Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = action).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val c = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurface else color
            IconSpot(icon, 34.dp, if (color == Color.Unspecified) MaterialTheme.colorScheme.primaryContainer else color.copy(alpha = 0.16f), if (color == Color.Unspecified) MaterialTheme.colorScheme.primary else color); Spacer(Modifier.width(14.dp)); Text(label, color = c, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }

    @Composable
    fun Rule() = HorizontalDivider(Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)

    LazyColumn(Modifier.fillMaxHeight().windowInsetsPadding(WindowInsets.systemBars), contentPadding = PaddingValues(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { onPage("settings:profile") }, verticalAlignment = Alignment.CenterVertically) {
                    UserFace(user, 50.dp); Spacer(Modifier.width(12.dp))
                    Column {
                        Text(user.nickname ?: user.username, fontSize = 23.sp, lineHeight = 26.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.6).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${user.tierLabel.ifBlank { "Free" }} plan", color = quiet, fontSize = 15.sp)
                    }
                }
                IconButton(onClick = close, modifier = Modifier.size(48.dp)) { Icon(Icons.Filled.Close, "Close menu", Modifier.size(26.dp)) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf(Tab.Wall, Tab.Files, Tab.Control).forEach { t -> Tile(t.icon, t.label, t == tab) { onTab(t) } } }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(Tab.Ai, Tab.Tasks).forEach { t -> Tile(t.icon, t.label, t == tab) { onTab(t) } }
                    Tile(Icons.Filled.SwapVert, "Send and receive") { onPage("transfers") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tile(Icons.Filled.Devices, "Devices") { onPage("devices") }
                    Tile(OwnIcons.Plug, "Connectors") { onPage("settings:connectors") }
                    Tile(Icons.Filled.Settings, "Settings") { onPage("settings") }
                }
            }
            Rule()
            Line(Icons.Filled.MeetingRoom, "Your rooms", action = onRooms)
            Line(Icons.Filled.Download, "Downloads") { onPage("downloads") }
            Line(Icons.Filled.Storage, "Storage") { onPage("storage") }
            Line(OwnIcons.AiKey, "AI providers") { onPage("settings:aiproviders") }
            Line(Icons.Filled.WorkspacePremium, "Plans") { onPage("settings:plans") }
            Line(Icons.Filled.Help, "Help") { onPage("settings:help") }
            Rule()
            Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("AI chats", Modifier.weight(1f), color = quiet, fontSize = 15.sp)
                TextButton(onClick = onNewChat) { Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("New chat") }
            }
            if (recents.size > 6) OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(bottom = 6.dp), singleLine = true, placeholder = { Text("Search chats") }, leadingIcon = { Icon(Icons.Outlined.Search, null) }, shape = RoundedCornerShape(10.dp))
        }
        val shown = recents.filter { query.isBlank() || it.optString("title").contains(query, true) }
        if (shown.isEmpty()) item { Text(if (query.isBlank()) "No chats yet" else "No match", Modifier.padding(horizontal = 12.dp, vertical = 8.dp), color = quiet) }
        items(shown) { c ->
            Text(
                c.optString("title"), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 16.sp,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onChat(c.optString("id")) }.padding(horizontal = 12.dp, vertical = 12.dp),
            )
        }
        item {
            Rule()
            Line(Icons.Outlined.Logout, "Log out", MaterialTheme.colorScheme.error, onLogout)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomScreen(
    session: RoomSession, user: User, store: Store, onExit: () -> Unit, onLogout: () -> Unit,
    onTheme: () -> Unit = {}, onUser: (User) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(Tab.Wall) }
    var inPc by remember { mutableStateOf(true) } // files: the chosen PC, or the room itself
    val pictures = rememberPcPictures(session)
    var loaded by remember { mutableStateOf(cachedJson(store, "devices:${session.code}")?.let { Api.devicesFrom(it) } ?: emptyList()) }
    // Accept and Remove: saved on the phone first, sent when there is a network.
    var deviceJobs by remember { mutableStateOf(DeviceJobs.read(store, session.code)) }
    var deviceNote by remember { mutableStateOf<String?>(null) }
    var removeNew by remember { mutableStateOf<DeviceRow?>(null) }
    val sending = remember { kotlinx.coroutines.sync.Mutex() }
    val devices = DeviceJobs.apply(loaded, deviceJobs)
    suspend fun sendDeviceJobs() {
        if (!sending.tryLock()) return
        try {
            val r = DeviceJobs.send(store, session)
            r.devices?.let { loaded = it }
            deviceJobs = DeviceJobs.read(store, session.code)
            val last = r.done.lastOrNull()
            if (last != null) deviceNote = if (last.op == "remove") "${last.name} is removed." else "Accepted."
            else if (r.problem != null) deviceNote = r.problem
        } finally { sending.unlock() }
    }
    fun answerDevice(d: DeviceRow, op: String, name: String) {
        DeviceJobs.add(store, session.code, DeviceJob(d.id, op, name))
        deviceJobs = DeviceJobs.read(store, session.code)
        deviceNote = if (op == "remove") "$name is removed." else "Accepted."
        scope.launch { sendDeviceJobs(); if (deviceJobs.isNotEmpty()) deviceNote = "Saved. It is sent when the internet is back." }
    }
    LaunchedEffect(session.code) { while (true) { if (deviceJobs.isNotEmpty()) sendDeviceJobs(); kotlinx.coroutines.delay(6000) } }
    LaunchedEffect(deviceNote) { if (deviceNote != null) { kotlinx.coroutines.delay(5000); deviceNote = null } }
    var targetId by remember { mutableStateOf(store.getString("target:${session.code}")) }
    var offline by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var chooser by remember { mutableStateOf(false) }
    var overlay by remember { mutableStateOf<String?>(null) } // "devices" or "settings[:page]"
    var openChat by remember { mutableStateOf<String?>(null) }   // a chat picked in the menu, opened in the AI tab
    var newChatKey by remember { mutableIntStateOf(0) }
    var recents by remember { mutableStateOf<List<org.json.JSONObject>>(emptyList()) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    PowerWatch(session)
    PcAskWatch(store)

    var gone by remember { mutableStateOf(false) } // this phone is not in the room any more
    fun loadDevices(quiet: Boolean = false) {
        scope.launch {
            if (!quiet) loading = true
            try {
                val j = Api.devices(session)
                cacheJson(store, "devices:${session.code}", j)
                loaded = Api.devicesFrom(j); offline = false
            } catch (e: Exception) {
                if (e is ApiException && e.status == 401) gone = true else offline = true
            }
            if (!quiet) loading = false
        }
    }
    // A PC that is switched on or off while the app is open is seen by itself.
    LaunchedEffect(Unit) { loadDevices(); while (true) { kotlinx.coroutines.delay(15_000); if (!gone) loadDevices(quiet = true) } }
    if (gone) AlertDialog(
        onDismissRequest = {},
        title = { Text("You are not in this room any more") },
        text = { Text("This phone was removed from \u201C${session.name}\u201D, or its place ended. Your files are still there. Open the room again to come back.") },
        confirmButton = { Button(onClick = onExit) { Text("Open your rooms") } },
    )
    // Only PCs can be controlled: browsers and phones (kind "web") are never targets.
    val others = devices.filter { it.id != session.deviceId && it.kind != "web" && !it.platform.contains("browser", true) }
    val target = others.firstOrNull { it.id == targetId } ?: others.firstOrNull { it.online }
    fun pick(d: DeviceRow) { targetId = d.id; store.putString("target:${session.code}", d.id); chooser = false }

    // Back returns to the wall. On the wall Back closes the app.
    BackHandler(enabled = tab != Tab.Wall) { tab = Tab.Wall }
    BackHandler(enabled = overlay == "devices") { overlay = null }

    LaunchedEffect(drawer.currentValue) {
        if (drawer.currentValue == DrawerValue.Open) runCatching {
            val a = Api.call("chatList", session = session).optJSONArray("chats") ?: org.json.JSONArray()
            recents = (0 until a.length()).map { a.getJSONObject(it) }
        }
    }
    // The menu comes from the left, where its button is.
    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = drawer.isOpen,
        drawerContent = {
            ModalDrawerSheet(Modifier.widthIn(max = 348.dp).fillMaxWidth(0.9f), drawerShape = RoundedCornerShape(0.dp), drawerContainerColor = MaterialTheme.colorScheme.surfaceContainer, windowInsets = WindowInsets(0, 0, 0, 0)) {
                run {
                    fun go(action: () -> Unit) { scope.launch { drawer.close() }; action() }
                    RoomMenu(
                        user, tab, recents,
                        close = { scope.launch { drawer.close() } },
                        onTab = { t -> go { tab = t } },
                        onPage = { p -> go { if (p == "devices") loadDevices(); overlay = p } },
                        onRooms = { go(onExit) },
                        onChat = { id -> go { openChat = id; tab = Tab.Ai } },
                        onNewChat = { go { newChatKey++; tab = Tab.Ai } },
                        onLogout = { go(onLogout) },
                    )
                }
            }
        },
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = {
                        // Where you are; on a tool the room's name stands under it. A tap goes back to the wall of PCs.
                        Column(Modifier.clip(RoundedCornerShape(8.dp)).clickable { tab = Tab.Wall }) {
                            Text(if (tab == Tab.Wall) session.name else tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.ExtraBold, fontSize = 21.sp, lineHeight = 24.sp, letterSpacing = (-0.6).sp)
                            if (tab != Tab.Wall) Text(session.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawer.open() } }, modifier = Modifier.size(48.dp)) { Icon(Icons.Outlined.Menu, "Menu", Modifier.size(30.dp)) }
                    },
                    actions = {
                        val liveN = Transfers.jobs.count { it.live }
                        IconButton(onClick = { Transfers.dialog = true }, modifier = Modifier.size(48.dp)) {
                            BadgedBox(badge = { if (liveN > 0) Badge { Text("$liveN") } }) { Icon(Icons.Outlined.Download, "Transfers", Modifier.size(26.dp)) }
                        }
                        Spacer(Modifier.width(4.dp))
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                )
            },
            bottomBar = {
                Column(Modifier.navigationBarsPadding()) { TransfersBar() }
            },
        ) { pad ->
            // Every tool switches on like a screen.
            val shown = remember(tab) { androidx.compose.animation.core.Animatable(if (tab == Tab.Wall) 1f else 0f) }
            LaunchedEffect(tab) { shown.animateTo(1f, androidx.compose.animation.core.tween(340, easing = androidx.compose.animation.core.CubicBezierEasing(0.2f, 0.9f, 0.25f, 1f))) }
            Column(Modifier.padding(pad).fillMaxSize()) {
            if (tab != Tab.Wall) PcRail(others, target?.id, if (tab == Tab.Files) !inPc || target == null else null, pictures, { inPc = false }) { pick(it); inPc = true }
            devices.firstOrNull { !it.accepted && it.id != session.deviceId }?.let { d ->
                NewDeviceCard(d, onAccept = { answerDevice(d, "accept", d.name) }, onRemove = { removeNew = d })
            } ?: deviceNote?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold) }
            Box(Modifier.weight(1f).fillMaxWidth().switchOn { shown.value }) {
                when (tab) {
                    Tab.Wall -> WallTab(session, user, others, loading, offline, target?.id, pictures,
                        onOpen = { pick(it); inPc = true; tab = Tab.Files }, onFiles = { inPc = false; tab = Tab.Files }, onAsk = { tab = Tab.Ai }, onRefresh = { loadDevices() })
                    Tab.Files -> key(inPc, target?.id) { FilesTab(session, user, store, target, inPc && target != null) }
                    Tab.Tasks -> TasksTab(session, user, target) { chooser = true }
                    Tab.Ai -> AiTab(session, user, target, openChat = openChat, newChatKey = newChatKey, onOpenedChat = { openChat = null }) { chooser = true }
                    Tab.Control -> LoadGate(user, onUser, "control") { ControlCenter(session, user, store, target, onChoose = { chooser = true }, devices = others, onTarget = { d -> targetId = d.id; store.putString("target:${session.code}", d.id) }) }
                }
            }
            }
        }
    }

    removeNew?.let { d -> RemoveDeviceDialog(d, onCancel = { removeNew = null }) { removeNew = null; answerDevice(d, "remove", d.name) } }
    TransfersDialog()
    LaunchedEffect(Upgrade.request) { if (Upgrade.request) { Upgrade.request = false; overlay = "settings:plans" } }
    overlay?.let { o ->
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            if (o == "transfers") {
                BackHandler { overlay = null }
                TransfersPage(session, user) { overlay = null }
            } else if (o == "downloads") {
                BackHandler { overlay = null }
                DownloadsPage { overlay = null }
            } else if (o == "storage") {
                BackHandler { overlay = null }
                StoragePage(session, user) { overlay = null }
            } else if (o == "devices") {
                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { overlay = null }) { Icon(Icons.Filled.ArrowBack, "Back") }
                        Text("Devices", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    DevicesTab(session, devices, offline, loading, target?.id, onRefresh = { loadDevices() }, onPick = { pick(it) }, pictures = pictures, state = deviceNote, onRemove = { answerDevice(it, "remove", it.name) })
                }
            } else {
                SettingsScreen(
                    user, store, emptyList(), onClose = { overlay = null }, onLogout = { overlay = null; onLogout() },
                    onTheme = onTheme, onUser = onUser, startPage = o.substringAfter("settings", "").removePrefix(":").ifBlank { null },
                )
            }
        }
    }

    if (chooser) {
        ModalBottomSheet(onDismissRequest = { chooser = false }) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
                Text("Select a device", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Only PCs can be controlled. Phones and browsers are not listed.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                if (others.isEmpty()) Text("No PC in this room yet. Install FileLink on a PC and join with the room code.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                groupPcs(others).forEach { e ->
                    when (e) {
                        is PcEntry.Single -> {
                            val d = e.device
                            ListItem(
                                headlineContent = { Text(d.name, fontWeight = FontWeight.Medium) },
                                supportingContent = { Text(if (d.online) "Online" else "Offline") },
                                leadingContent = { DeviceFace(d.name, d.online, picture = pictures[d.name]) },
                                trailingContent = { if (d.id == target?.id) Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary) },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { pick(d) },
                            )
                        }
                        is PcEntry.Group -> {
                            var open by remember(e.pc) { mutableStateOf(e.members.any { it.first.id == target?.id }) }
                            ListItem(
                                headlineContent = { Text(e.title, fontWeight = FontWeight.Medium) },
                                supportingContent = { Text("${e.members.size} users · ${e.members.count { it.first.online }} connected") },
                                leadingContent = { DeviceFace(e.title, e.members.any { it.first.online }) },
                                trailingContent = { Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, "Users") },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { open = !open },
                            )
                            if (open) e.members.forEach { (d, user) ->
                                ListItem(
                                    headlineContent = { Text(user) },
                                    supportingContent = { Text(if (d.online) "Online" else "Offline") },
                                    trailingContent = { if (d.id == target?.id) Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary) },
                                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                    modifier = Modifier.padding(start = 28.dp).clip(RoundedCornerShape(8.dp)).clickable { pick(d) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private val HAS_PICTURE = Regex("\\.(png|jpe?g|jfif|gif|webp|bmp|heic|avif|tiff?|ico|mp4|mov|mkv|avi|webm|m4v|wmv|3gp|mp3|m4a|flac|exe|msi|lnk|url|pdf|docx?|xlsx?|pptx?|psd|apk)$", RegexOption.IGNORE_CASE)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FilesTab(session: RoomSession, user: User, store: Store, target: DeviceRow?, pcMode: Boolean) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var path by remember { mutableStateOf("/") }
    var folders by remember { mutableStateOf<List<FolderRow>>(emptyList()) }
    var files by remember { mutableStateOf<List<FileRow>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var offline by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    val selected = remember { mutableStateListOf<String>() } // PC file paths picked to add to the room
    var adding by remember { mutableStateOf(false) }
    var props by remember { mutableStateOf<PropItem?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf(false) }
    var folderName by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf(false) }

    fun join(dir: String, name: String) = if (dir == "/") "/$name" else dir.trimEnd('/') + "/" + name

    fun apply(j: JSONObject) {
        if (pcMode) {
            val fo = j.optJSONArray("folders") ?: org.json.JSONArray()
            val fi = j.optJSONArray("files") ?: org.json.JSONArray()
            folders = (0 until fo.length()).map { val n = fo.getJSONObject(it).optString("name"); FolderRow(n, join(path, n)) }
            files = (0 until fi.length()).map { val o = fi.getJSONObject(it); FileRow(join(path, o.optString("name")), o.optString("name"), o.optLong("size"), "", o.optLong("mtime").toString()) }
        } else {
            val (fo, fi) = Api.filesFrom(j)
            folders = fo; files = fi
        }
    }

    fun load() {
        scope.launch {
            loading = true; error = null
            val key = "files:${session.code}:${if (pcMode) "pc:" + (target?.id ?: "") else "room"}:$path"
            try {
                val j = if (pcMode) {
                    if (target == null) throw ApiException("Select a device first", 400)
                    Api.rpc(session, target.id, "list", mapOf("path" to path))
                } else Api.ls(session, path, user)
                cacheJson(store, key, j); apply(j); offline = false
            } catch (e: ApiException) {
                error = msg(e); folders = emptyList(); files = emptyList()
            } catch (e: Exception) {
                offline = true
                cachedJson(store, key)?.let { apply(it) } ?: run { folders = emptyList(); files = emptyList() }
            }
            loading = false
        }
    }
    // The real pictures of the PC's files and apps, from the room's saved copy or fresh from the PC.
    var pictures by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(files, pcMode, target?.id) {
        pictures = emptyMap()
        if (!pcMode || target == null) return@LaunchedEffect
        files.filter { HAS_PICTURE.containsMatchIn(it.name) }.take(400).chunked(24).forEach { part ->
            val r = runCatching { Api.call("fileIcons", mapOf("target" to target.id, "path" to path, "files" to part.map { mapOf("name" to it.name, "size" to it.size, "mtime" to (it.created.toLongOrNull() ?: 0L)) }), session = session) }.getOrNull() ?: return@LaunchedEffect
            r.optJSONObject("icons")?.let { o -> pictures = pictures + o.keys().asSequence().associateWith { k -> o.getString(k) } }
            if (!r.optBoolean("supported", true)) return@LaunchedEffect
        }
    }
    val appCtx = androidx.compose.ui.platform.LocalContext.current
    var pickedUris by remember { mutableStateOf<List<android.net.Uri>>(emptyList()) }
    var sendSelected by remember { mutableStateOf(false) }
    var previewName by remember { mutableStateOf<String?>(null) }
    var previewBmp by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var previewId by remember { mutableStateOf("") }
    var previewRow by remember { mutableStateOf<FileRow?>(null) }
    var previewJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var previewGot by remember { mutableStateOf(0L to 0L) }
    var previewProblem by remember { mutableStateOf<String?>(null) }
    var cutItems by remember { mutableStateOf<List<FileRow>>(emptyList()) }
    var cutFrom by remember { mutableStateOf("/") }
    var renameOne by remember { mutableStateOf<FileRow?>(null) }
    var renameText by remember { mutableStateOf("") }
    var roomSend by remember { mutableStateOf<List<FileRow>>(emptyList()) }
    fun openPreview(f: FileRow) {
        Preview.blockReason(f.name, f.size)?.let { error = it; return }
        previewJob?.cancel()
        previewName = f.name; previewId = f.id; previewRow = f; previewProblem = null; previewGot = 0L to f.size
        previewJob = scope.launch {
            try {
                val file = Preview.fetch(appCtx, session, user, f.id, f.name) { previewGot = it to f.size }
                if (Preview.isImage(f.name)) {
                    val b = Preview.bitmap(file)
                    if (b != null) { previewBmp = b; return@launch }
                }
                previewName = null
                if (!Preview.open(appCtx, file)) error = "No app on this phone can open ${f.name}. Use the download button."
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { previewProblem = msg(e) }
        }
    }
    if (previewName != null && previewBmp == null) OpeningFile(previewName!!, previewGot, previewProblem, onRetry = { previewRow?.let { openPreview(it) } }, onClose = { previewJob?.cancel(); Preview.stop(); previewName = null })
    previewBmp?.let { b ->
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { previewBmp = null; previewName = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(Modifier.fillMaxSize(), color = Color.Black) {
                Box(Modifier.fillMaxSize()) {
                    androidx.compose.foundation.Image(b.asImageBitmap(), previewName, Modifier.fillMaxSize().padding(top = 56.dp), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
                    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { previewBmp = null; previewName = null }) { Icon(Icons.Filled.Close, "Close", tint = Color.White) }
                        Text(previewName ?: "", Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = { Transfers.downloadRoom(appCtx, session, user, previewId, previewName ?: "file"); note = "Added to transfers" }) { Icon(Icons.Filled.Download, "Download", tint = Color.White) }
                    }
                }
            }
        }
    }
    if (roomSend.isNotEmpty()) SendToDialog(session, "Send ${roomSend.size} to", allowRoom = false, excludeId = null,
        onDismiss = { roomSend = emptyList() }) { dest ->
        val l = roomSend; roomSend = emptyList()
        if (dest != null) { l.forEach { Transfers.roomToPc(session, it.id, it.name, dest) }; selected.clear(); selecting = false; note = "Added to transfers" }
    }
    renameOne?.let { f ->
        AlertDialog(
            onDismissRequest = { renameOne = null }, title = { Text("Rename") },
            text = { OutlinedTextField(renameText, { renameText = it }, singleLine = true, label = { Text("New name") }) },
            confirmButton = {
                TextButton(enabled = renameText.isNotBlank() && renameText != f.name, onClick = {
                    renameOne = null
                    scope.launch {
                        try {
                            if (pcMode) {
                                val r = Api.rpc(session, target!!.id, "rename", mapOf("path" to f.id, "name" to renameText.trim()))
                                if (r.optString("error").isNotBlank()) throw ApiException(r.optString("error"), 400)
                            } else {
                                val it = JSONObject().put("kind", "file").put("name", f.name).put("id", f.id).put("path", path)
                                Api.call("rename", mapOf("item" to it, "name" to renameText.trim()), session = session, user = user)
                            }
                            note = "Renamed"; selected.clear(); selecting = false; load()
                        } catch (e: Exception) { error = msg(e) }
                    }
                }) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renameOne = null }) { Text("Cancel") } },
        )
    }
    val picker = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) pickedUris = uris
    }
    var showPicker by remember { mutableStateOf(false) }
    if (showPicker) FileLinkPicker(onDismiss = { showPicker = false }, onPicked = { showPicker = false; pickedUris = it })
    if (pickedUris.isNotEmpty()) SendToDialog(session, "Send ${pickedUris.size} file${if (pickedUris.size == 1) "" else "s"} to", allowRoom = true, excludeId = null,
        onDismiss = { pickedUris = emptyList() }) { dest ->
        val list = pickedUris; pickedUris = emptyList()
        list.forEach { Transfers.sendLocal(appCtx, session, it, if (dest == null && !pcMode) path else "/", dest) { ok -> if (ok && dest == null && !pcMode) load() } }
        note = "Added to transfers"
    }
    if (sendSelected) SendToDialog(session, "Send ${selected.size} to", allowRoom = true, excludeId = target?.id,
        onDismiss = { sendSelected = false }) { dest ->
        sendSelected = false
        selected.toList().forEach { p -> Transfers.pcPush(session, target!!, p, dest) }
        selected.clear(); selecting = false; note = "Added to transfers"
    }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var deep by remember { mutableStateOf<List<Pair<String, Boolean>>>(emptyList()) }
    var deepNote by remember { mutableStateOf<String?>(null) }
    var deepBusy by remember { mutableStateOf(false) }
    val q = query.trim().lowercase()
    val shownFolders = if (q.isEmpty()) folders else folders.filter { it.name.lowercase().contains(q) }
    val shownFiles = if (q.isEmpty()) files else files.filter { it.name.lowercase().contains(q) }
    // On a PC the search also looks inside subfolders (the PC does the walking).
    LaunchedEffect(q, pcMode, target?.id, path) {
        deep = emptyList(); deepNote = null
        if (!pcMode || target == null || q.length < 2) { deepBusy = false; return@LaunchedEffect }
        delay(450); deepBusy = true
        try {
            val r = Api.rpc(session, target.id, "search", mapOf("path" to path, "query" to q), readTimeoutMs = 60_000)
            val a = r.optJSONArray("matches")
            deep = (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it).let { o -> o.optString("path") to o.optBoolean("dir") } }
            deepNote = r.optString("note").ifBlank { null }
        } catch (e: Exception) { deepNote = msg(e) }
        deepBusy = false
    }
    LaunchedEffect(path, pcMode, target?.id) { load() }
    BackHandler(enabled = selecting) { selecting = false; selected.clear() }
    BackHandler(enabled = path != "/" && !selecting) { path = path.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" } }

    Column(Modifier.fillMaxSize()) {
        OfflineBanner(offline)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (path == "/") (if (pcMode) target?.name ?: "PC files" else "Kept in the room") else path,
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(if (searching) Icons.Filled.SearchOff else Icons.Filled.Search, "Search") }
            TextButton(onClick = { selecting = !selecting; if (!selecting) selected.clear() }) { Text(if (selecting) "Done" else "Select") }
            IconButton(onClick = { showPicker = true }) { Icon(Icons.Filled.Upload, "Send a file") }
            IconButton(onClick = { folderName = ""; newFolder = true }) { Icon(Icons.Filled.Add, "New folder") }
            IconButton(enabled = !loading, onClick = { load() }) {
                if (loading) ClaudeSpinner(Modifier.size(20.dp), strokeWidth = 2.dp) else Icon(Icons.Filled.Refresh, "Refresh")
            }
        }
        if (searching) OutlinedTextField(
            query, { query = it }, singleLine = true, shape = RoundedCornerShape(8.dp),
            placeholder = { Text(if (pcMode) "Search this folder and its subfolders" else "Search this folder") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "Clear") } },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        )
        if (loading) LoadingRow()
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
        note?.let { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp)) }
        Box(Modifier.weight(1f)) {
            if (loading && folders.isEmpty() && files.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { ClaudeSpinner() }
            } else if (shownFolders.isEmpty() && shownFiles.isEmpty() && deep.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(if (pcMode && target == null) "Choose a computer first" else if (q.isNotEmpty()) (if (deepBusy) "Searching…" else "No match for \"$query\"") else "Nothing here", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(contentPadding = PaddingValues(12.dp, 0.dp, 12.dp, 24.dp)) {
                    items(shownFolders) { f ->
                        ListItem(
                            headlineContent = { Text(f.name, fontWeight = FontWeight.Medium) },
                            leadingContent = { Icon(Icons.Filled.Folder, null, tint = MaterialTheme.colorScheme.primary) },
                            trailingContent = { Icon(Icons.Filled.ChevronRight, null) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).combinedClickable(
                                onClick = { selected.clear(); path = f.path },
                                onLongClick = { props = PropItem(f.name, f.path, true, 0L, f.path) },
                            ),
                        )
                    }
                    items(shownFiles) { f ->
                        val picked = selecting && f.id in selected
                        ListItem(
                            headlineContent = { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text(if (pcMode) size(f.size) else "${size(f.size)}  ·  ${f.from}", maxLines = 1) },
                            leadingContent = {
                                if (selecting) Checkbox(picked, { if (it) selected.add(f.id) else selected.remove(f.id) })
                                else pictures[f.name]?.let { IconBox(it, 40) } ?: Icon(Icons.Filled.InsertDriveFile, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            },
                            trailingContent = {
                                if (!selecting) IconButton(onClick = {
                                    if (pcMode) Transfers.downloadPc(appCtx, session, target!!, f.id)
                                    else Transfers.downloadRoom(appCtx, session, user, f.id, f.name)
                                    note = "Added to transfers"
                                }) { Icon(Icons.Filled.Download, "Download") }
                            },
                            colors = ListItemDefaults.colors(containerColor = if (picked) MaterialTheme.colorScheme.primaryContainer else Color.Transparent),
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).combinedClickable(
                                onClick = {
                                    if (selecting) { if (picked) selected.remove(f.id) else selected.add(f.id) }
                                    else if (pcMode) props = PropItem(f.name, f.id, false, f.size, f.id)
                                    else openPreview(f)
                                },
                                onLongClick = { props = PropItem(f.name, if (pcMode) f.id else path, false, f.size, f.id, f.from, f.created) },
                            ),
                        )
                    }
                    if (pcMode && q.length >= 2) {
                        item { Text(if (deepBusy) "Searching subfolders…" else "In subfolders", Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
                        items(deep) { (pth, isDir) ->
                            ListItem(
                                headlineContent = { Text(pth.substringAfterLast('/'), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingContent = { Text(pth.substringBeforeLast('/', "/").ifEmpty { "/" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingContent = { Icon(if (isDir) Icons.Filled.Folder else Icons.Filled.InsertDriveFile, null, tint = MaterialTheme.colorScheme.primary) },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                    if (isDir) { query = ""; searching = false; path = pth } else props = PropItem(pth.substringAfterLast('/'), pth, false, 0L, pth)
                                },
                            )
                        }
                        deepNote?.let { item { Text(it, Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                    }
                }
            }
        }
        props?.let { p ->
            PropertiesSheet(
                p, pcMode, session, user, target, path,
                onClose = { props = null },
                onSelect = { props = null; selecting = true; selected.add(p.id) },
                onChanged = { m -> props = null; note = m; load() },
                onError = { m -> props = null; error = m },
            )
        }
        if (cutItems.isNotEmpty() && !pcMode) Surface(color = MaterialTheme.colorScheme.secondaryContainer) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${cutItems.size} to move", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                TextButton(onClick = { cutItems = emptyList() }) { Text("Cancel") }
                Button(enabled = !adding && path != cutFrom, onClick = {
                    val items = cutItems.map { JSONObject().put("kind", "file").put("name", it.name).put("id", it.id).put("path", cutFrom) }
                    scope.launch {
                        adding = true
                        try { Api.call("cpmv", mapOf("items" to items, "dest" to path, "mode" to "move"), session = session, user = user); note = "Moved"; cutItems = emptyList(); load() }
                        catch (e: Exception) { error = msg(e) }
                        adding = false
                    }
                }) { Text("Paste here") }
            }
        }
        if (selecting) {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(onClick = { selected.clear(); selecting = false }) { Icon(Icons.Filled.Close, "Cancel") }
                    Text("${selected.size} selected", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                    var more by remember { mutableStateOf(false) }
                    val one = if (selected.size == 1) files.firstOrNull { it.id in selected } else null
                    IconButton(enabled = !adding && selected.isNotEmpty(), onClick = {
                        files.filter { it.id in selected }.forEach { f ->
                            if (pcMode) Transfers.downloadPc(appCtx, session, target!!, f.id) else Transfers.downloadRoom(appCtx, session, user, f.id, f.name)
                        }
                        note = "Added to transfers"; selected.clear(); selecting = false
                    }) { Icon(Icons.Filled.Download, "Download") }
                    IconButton(enabled = !adding && selected.isNotEmpty(), onClick = {
                        if (tierRank(user.tierLabel) < 1) error = "Sending files between devices is part of Pro. Open Settings → Plans." else if (pcMode) sendSelected = true else roomSend = files.filter { it.id in selected }
                    }) { Icon(Icons.Filled.Send, "Send to") }
                    IconButton(enabled = !adding && selected.isNotEmpty(), onClick = { if (pcMode && tierRank(user.tierLabel) < 2) error = "Deleting files on a PC is part of Extended. Open Settings → Plans." else confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete", tint = MaterialTheme.colorScheme.error) }
                    Box {
                        IconButton(onClick = { more = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                            DropdownMenuItem(text = { Text("Rename") }, enabled = one != null, leadingIcon = { Icon(Icons.Filled.Edit, null) },
                                onClick = { more = false; if (pcMode && tierRank(user.tierLabel) < 2) error = "Renaming files on a PC is part of Extended. Open Settings → Plans." else one?.let { renameText = it.name; renameOne = it } })
                            DropdownMenuItem(text = { Text("Properties") }, enabled = one != null, leadingIcon = { Icon(Icons.Filled.Info, null) },
                                onClick = { more = false; one?.let { props = PropItem(it.name, if (pcMode) it.id else path, false, it.size, it.id, it.from, it.created) } })
                            if (!pcMode) DropdownMenuItem(text = { Text("Cut") }, enabled = selected.isNotEmpty(), leadingIcon = { Icon(Icons.Filled.ContentCut, null) },
                                onClick = { more = false; cutItems = files.filter { it.id in selected }; cutFrom = path; selected.clear(); selecting = false; note = "${cutItems.size} cut — open a folder and tap Paste" })
                            DropdownMenuItem(text = { Text("Select all") }, leadingIcon = { Icon(Icons.Filled.SelectAll, null) },
                                onClick = { more = false; files.forEach { selected.add(it.id) } })
                        }
                    }
                }
            }
        }
        if (newFolder) AlertDialog(
            onDismissRequest = { newFolder = false },
            title = { Text("New folder") },
            text = { OutlinedTextField(folderName, { folderName = it }, singleLine = true, label = { Text("Folder name") }) },
            confirmButton = {
                TextButton(enabled = folderName.isNotBlank(), onClick = {
                    newFolder = false
                    val n = folderName.trim()
                    scope.launch {
                        try {
                            if (pcMode) {
                                val r = Api.rpc(session, target!!.id, "mkdir", mapOf("path" to join(path, n)))
                                if (r.optString("error").isNotBlank()) throw ApiException(r.optString("error"), 400)
                            } else Api.call("mkdir", mapOf("path" to path, "name" to n), session = session, user = user)
                            note = "Folder created"; load()
                        } catch (e: Exception) { error = msg(e) }
                    }
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { newFolder = false }) { Text("Cancel") } },
        )
        if (confirmDelete) AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${selected.size} file${if (selected.size == 1) "" else "s"}?") },
            text = { Text("This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    val picks = selected.toList()
                    scope.launch {
                        adding = true
                        try {
                            if (pcMode) for (p in picks) {
                                val r = Api.rpc(session, target!!.id, "delete", mapOf("path" to p))
                                if (r.optString("error").isNotBlank()) throw ApiException(r.optString("error"), 400)
                            } else {
                                val items = files.filter { it.id in picks }.map { JSONObject().put("kind", "file").put("name", it.name).put("id", it.id).put("path", path) }
                                Api.call("rm", mapOf("items" to items), session = session, user = user)
                            }
                            note = "Deleted"; selected.clear(); selecting = false; load()
                        } catch (e: Exception) { error = msg(e) }
                        adding = false
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun DevicesTab(
    session: RoomSession, devices: List<DeviceRow>, offline: Boolean, loading: Boolean, selectedId: String?,
    onRefresh: () -> Unit, onPick: (DeviceRow) -> Unit, pictures: Map<String, androidx.compose.ui.graphics.ImageBitmap> = emptyMap(),
    state: String? = null, onRemove: (DeviceRow) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf<DeviceRow?>(null) }
    var details by remember { mutableStateOf<DeviceRow?>(null) }
    details?.let { d -> DevicePage(session, d.name, d.online, if (d.id == session.deviceId) null else ({ details = null; onPick(d) })) { details = null } }
    var rename by remember { mutableStateOf<DeviceRow?>(null) }
    var delete by remember { mutableStateOf<DeviceRow?>(null) }
    var newName by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var selecting by remember { mutableStateOf(false) }
    val picked = remember { mutableStateListOf<String>() }
    var confirmBulk by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    val removable = devices.filter { it.id != session.deviceId }
    Column(Modifier.fillMaxSize()) {
        OfflineBanner(offline)
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (selecting) "${picked.size} selected" else "${devices.count { it.online }} online · ${devices.size} total", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (selecting) {
                TextButton(onClick = { if (picked.size == removable.size) picked.clear() else { picked.clear(); picked.addAll(removable.map { it.id }) } }) { Text(if (picked.size == removable.size && removable.isNotEmpty()) "Clear" else "Select all") }
                TextButton(enabled = picked.isNotEmpty(), onClick = { confirmBulk = true }) { Text("Delete (${picked.size})", color = if (picked.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
                IconButton(onClick = { selecting = false; picked.clear() }) { Icon(Icons.Filled.Close, "Done selecting") }
            } else {
                TextButton(onClick = { selecting = true }) { Text("Select") }
                IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, "Refresh") }
            }
        }
        if (loading && devices.isEmpty()) Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { ClaudeSpinner() }
        (state ?: note)?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.primary) }
        LazyColumn(contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(devices, key = { it.id }) { d ->
                val mine = d.id == session.deviceId
                Card(
                    onClick = { if (selecting) { if (!mine) { if (d.id in picked) picked.remove(d.id) else picked.add(d.id) } } else if (d.kind != "web") details = d },
                    shape = RoundedCornerShape(8.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                ) {
                    Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (selecting) Checkbox(d.id in picked, { if (it) picked.add(d.id) else picked.remove(d.id) }, enabled = !mine)
                        if (d.kind == "web") UserFace(d.name, pictures[d.name], 44.dp) else DeviceFace(d.name, d.online, picture = pictures[d.name])
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(d.name + if (mine) "  (this phone)" else "", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOf(d.platform, d.kind, if (d.version.isNotBlank()) "v${d.version}" else "").filter { it.isNotBlank() }.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (d.id == selectedId) Text("Selected", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        Text(if (d.online) "Online" else "Offline", style = MaterialTheme.typography.labelMedium)
                        Box {
                            IconButton(onClick = { menu = d }) { Icon(Icons.Filled.MoreVert, "Device options") }
                            DropdownMenu(expanded = menu?.id == d.id, onDismissRequest = { menu = null }) {
                                if (d.kind != "web") DropdownMenuItem(text = { Text("Details, activity and recordings") }, leadingIcon = { Icon(Icons.Filled.Insights, null) }, onClick = { menu = null; details = d })
                                if (!mine && d.kind != "web") DropdownMenuItem(text = { Text("Select for control") }, leadingIcon = { Icon(Icons.Filled.CheckCircle, null) }, onClick = { menu = null; onPick(d) })
                                DropdownMenuItem(text = { Text("Rename") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { menu = null; newName = d.name; rename = d })
                                if (!mine) DropdownMenuItem(text = { Text("Remove from room") }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, onClick = { menu = null; delete = d })
                            }
                        }
                    }
                }
            }
        }
    }
    rename?.let { d ->
        AlertDialog(
            onDismissRequest = { rename = null },
            title = { Text("Rename device") },
            text = { OutlinedTextField(newName, { newName = it.take(23) }, singleLine = true, label = { Text("Name") }, shape = RoundedCornerShape(8.dp)) },
            confirmButton = {
                TextButton(enabled = newName.isNotBlank(), onClick = {
                    rename = null
                    scope.launch {
                        note = try { Api.renameDevice(session, d.id, newName.trim()); onRefresh(); "Renamed to ${newName.trim()}" } catch (e: Exception) { msg(e) }
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { rename = null }) { Text("Cancel") } },
        )
    }
    if (confirmBulk) {
        val n = picked.size
        AlertDialog(
            onDismissRequest = { confirmBulk = false },
            title = { Text("Delete $n device${if (n == 1) "" else "s"}?") },
            text = { Text("Are you sure you want to remove $n device${if (n == 1) "" else "s"} from this room? A PC can join again with the room code.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmBulk = false
                    val gone = devices.filter { it.id in picked }
                    picked.clear(); selecting = false
                    gone.forEach(onRemove)
                }) { Text("Delete $n", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmBulk = false }) { Text("Cancel") } },
        )
    }
    delete?.let { d -> RemoveDeviceDialog(d, onCancel = { delete = null }) { delete = null; onRemove(d) } }
}

@Composable
fun MoreTab(session: RoomSession, user: User, store: Store, onExit: () -> Unit, onLogout: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(shape = RoundedCornerShape(8.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.padding(18.dp)) {
                Text(user.nickname ?: user.username, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(user.tierLabel.ifBlank { "FileLink account" } + " plan", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Text("Room code ${session.code}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("This phone appears as \"${session.deviceName}\"", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        OutlinedButton(onClick = onExit, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(8.dp)) {
            Icon(Icons.Filled.ArrowBack, null); Spacer(Modifier.width(8.dp)); Text("Your rooms")
        }
        OutlinedButton(onClick = onLogout, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(8.dp)) {
            Icon(Icons.Filled.Logout, null); Spacer(Modifier.width(8.dp)); Text("Log out")
        }
        Text(
            "FileLink for Android 2.0. Saved lists stay visible offline. Controlling a PC and opening files need a connection.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun size(b: Long): String = when {
    b >= 1_073_741_824 -> "%.1f GB".format(b / 1_073_741_824.0)
    b >= 1_048_576 -> "%.1f MB".format(b / 1_048_576.0)
    b >= 1024 -> "%.0f KB".format(b / 1024.0)
    else -> "$b B"
}


data class PropItem(
    val name: String, val path: String, val folder: Boolean, val size: Long, val id: String,
    val from: String = "", val created: String = "",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PropertiesSheet(
    p: PropItem, pc: Boolean, session: RoomSession, user: User, target: DeviceRow?, dir: String,
    onClose: () -> Unit, onSelect: () -> Unit, onChanged: (String) -> Unit, onError: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val clip = androidx.compose.ui.platform.LocalClipboardManager.current
    val rank = tierRank(user.tierLabel)
    fun gate(min: Int, what: String, f: () -> Unit) { if (rank < min) onError("$what is part of ${planName(min)}. Open Settings → Plans.") else f() }
    var sendTo by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf(p.name) }
    var busy by remember { mutableStateOf(false) }
    val ext = p.name.substringAfterLast('.', "").uppercase()
    val kind = if (p.folder) "Folder" else if (ext.isBlank()) "File" else "$ext file"
    val where = if (pc) (target?.name ?: "PC") else "Room storage"
    val shownPath = if (pc) p.path else if (dir == "/") "/" + p.name else dir.trimEnd('/') + "/" + p.name

    fun run(done: String, block: suspend () -> Unit) {
        scope.launch {
            busy = true
            try { block(); onChanged(done) } catch (e: Exception) { onError(msg(e)) }
            busy = false
        }
    }
    val item = JSONObject().put("kind", if (p.folder) "folder" else "file").put("name", p.name).put("id", p.id).put("path", if (p.folder) p.path else dir)

    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (p.folder) Icons.Filled.Folder else Icons.Filled.InsertDriveFile, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(36.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(p.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("Properties", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(12.dp))
            @Composable fun line(k: String, v: String) {
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(k, Modifier.width(86.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    Text(v, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                }
            }
            line("Type", kind)
            if (!p.folder) line("Size", size(p.size))
            line("Location", where)
            line("Path", shownPath)
            if (p.from.isNotBlank()) line("Sent by", p.from)
            if (p.created.isNotBlank()) line("Added", p.created)
            Spacer(Modifier.height(10.dp))
            HorizontalDivider()
            @Composable fun action(icon: ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
                ListItem(
                    headlineContent = { Text(label, color = if (danger) MaterialTheme.colorScheme.error else Color.Unspecified) },
                    leadingContent = { Icon(icon, null, tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !busy) { onClick() },
                )
            }
            if (busy) LoadingRow()
            if (pc) {
                if (!p.folder) action(Icons.Filled.Send, if (rank < 1) "Send to… (Pro plan)" else "Send to…") { gate(1, "Sending files between devices") { sendTo = true } }
                if (!p.folder) action(Icons.Filled.Download, "Download to phone") {
                    Transfers.downloadPc(ctx, session, target!!, p.path); onChanged("Added to transfers")
                }
                if (!p.folder) action(Icons.Filled.CheckCircle, "Select several") { onSelect() }
            } else if (!p.folder) {
                action(Icons.Filled.Send, if (rank < 1) "Send to another device… (Pro plan)" else "Send to another device…") { gate(1, "Sending files between devices") { sendTo = true } }
                action(Icons.Filled.Download, "Download") {
                    Transfers.downloadRoom(ctx, session, user, p.id, p.name); onChanged("Added to transfers")
                }
            }
            action(Icons.Filled.ContentCopy, "Copy ${if (pc) "path" else "name"}") {
                clip.setText(androidx.compose.ui.text.AnnotatedString(if (pc) p.path else p.name)); onChanged("Copied")
            }
            action(Icons.Filled.Edit, if (pc && rank < 2) "Rename (Extended plan)" else "Rename") { if (pc) gate(2, "Renaming files on a PC") { renaming = true } else renaming = true }
            action(Icons.Filled.Delete, if (pc && rank < 2) "Delete (Extended plan)" else "Delete", danger = true) { if (pc) gate(2, "Deleting files on a PC") { deleting = true } else deleting = true }
        }
    }

    if (sendTo) SendToDialog(session, "Send ${p.name} to", allowRoom = pc, excludeId = if (pc) target?.id else null, onDismiss = { sendTo = false }) { dest ->
        sendTo = false
        if (pc) Transfers.pcPush(session, target!!, p.path, dest)
        else if (dest != null) Transfers.roomToPc(session, p.id, p.name, dest)
        onChanged("Added to transfers")
    }
    if (renaming) AlertDialog(
        onDismissRequest = { renaming = false },
        title = { Text("Rename") },
        text = { OutlinedTextField(newName, { newName = it }, singleLine = true, label = { Text("New name") }) },
        confirmButton = {
            TextButton(enabled = newName.isNotBlank() && newName != p.name, onClick = {
                renaming = false
                if (pc) run("Renamed") {
                    val r = Api.rpc(session, target!!.id, "rename", mapOf("path" to p.path, "name" to newName.trim()))
                    if (r.optString("error").isNotBlank()) throw ApiException(r.optString("error"), 400)
                } else run("Renamed") { Api.call("rename", mapOf("item" to item, "name" to newName.trim()), session = session, user = user) }
            }) { Text("Rename") }
        },
        dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
    )
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete ${p.name}?") },
        text = { Text(if (p.folder) "The folder and everything inside it will be deleted." else "This file will be deleted.") },
        confirmButton = {
            TextButton(onClick = {
                deleting = false
                if (pc) run("Deleted") {
                    val r = Api.rpc(session, target!!.id, "delete", mapOf("path" to p.path))
                    if (r.optString("error").isNotBlank()) throw ApiException(r.optString("error"), 400)
                } else run("Deleted") { Api.call("rm", mapOf("items" to listOf(item)), session = session, user = user) }
            }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
    )
}


/** A spinner while a request runs. Back and the X always leave it, also when the network is gone; the caller clears it at the end. */
@Composable
fun BusyDialog(text: String, onClose: () -> Unit) {
    var slow by remember(text) { mutableStateOf(false) }
    LaunchedEffect(text) { kotlinx.coroutines.delay(8_000); slow = true }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
    ) {
        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(Modifier.padding(start = 24.dp, end = 8.dp, top = 16.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                ClaudeSpinner(Modifier.size(28.dp), strokeWidth = 3.dp)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f, fill = false)) {
                    Text(text, style = MaterialTheme.typography.bodyLarge)
                    if (slow) Text("This is taking longer than usual. Your connection may be slow.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") }
            }
        }
    }
}

/** FileLink Demo opens straight into its pretend lab: nothing to sign in to. */
@Composable
fun DemoStart(onDone: (User) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var failed by remember { mutableStateOf(false) }
    var again by remember { mutableStateOf(0) }
    LaunchedEffect(again) {
        failed = false
        try { onDone(Demo.start(ctx)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failed = true }
    }
    Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center) {
        Text("FileLink Demo", style = MaterialTheme.typography.headlineLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            if (failed) "The demo could not start. Update Android System WebView in the Play Store, then try again."
            else "Setting up a computer lab with four pretend PCs. Nothing you do here reaches a real PC.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        if (failed) Button(onClick = { again++ }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(8.dp)) { Text("Try again") }
        else LoadingRow()
    }
}
