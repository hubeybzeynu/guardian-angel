package com.filelink.app

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
        shape = RoundedCornerShape(14.dp),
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

    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()
            .verticalScroll(rememberScrollState()).padding(28.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(76.dp).clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.Send, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(34.dp)) }
        Spacer(Modifier.height(18.dp))
        Text("FileLink", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(
            if (creating) "Create your account" else "Log in to continue",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(28.dp))
        OutlinedTextField(
            value = username, onValueChange = { username = it.trim() }, singleLine = true,
            label = { Text("Username") }, modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
        )
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = password, onValueChange = { password = it }, singleLine = true,
            label = { Text("Password") }, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            shape = RoundedCornerShape(16.dp),
        )
        error?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(20.dp))
        Button(
            enabled = !busy && username.isNotEmpty() && password.length >= 6,
            onClick = {
                busy = true; error = null
                scope.launch {
                    try {
                        if (creating) recovery = Api.signup(username, password)
                        else onDone(Api.login(username, password))
                    } catch (e: Exception) {
                        error = msg(e)
                    }
                    busy = false
                }
            },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = RoundedCornerShape(26.dp),
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
            else Text(if (creating) "Create account" else "Log in", fontWeight = FontWeight.SemiBold)
        }
        TextButton(onClick = { creating = !creating; error = null }) {
            Text(if (creating) "I already have an account" else "No account yet? Create one")
        }
    }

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
            confirmButton = { TextButton(onClick = { recovery = null; onDone(u) }) { Text("I saved it") } },
        )
    }
}

// ───────────────────────── Rooms ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomsScreen(user: User, store: Store, onEnter: (RoomSession) -> Unit, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    var rooms by remember { mutableStateOf(cachedJson(store, "rooms")?.let { Api.roomsFrom(it) } ?: emptyList()) }
    var offline by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var busyCode by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var joinOpen by remember { mutableStateOf(false) }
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

    fun enter(c: String) {
        scope.launch {
            busyCode = c; error = null
            try {
                onEnter(Api.join(c, user, store.deviceKey()))
            } catch (e: Exception) {
                error = msg(e)
            }
            busyCode = null
        }
    }
    LaunchedEffect(Unit) { refresh() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Your rooms", fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                actions = {
                    IconButton(onClick = { refresh() }) { Icon(Icons.Filled.Refresh, "Refresh") }
                    IconButton(onClick = onLogout) { Icon(Icons.Filled.Logout, "Log out") }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { joinOpen = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("Join with code") },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            OfflineBanner(offline)
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            }
            if (loading && rooms.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else if (rooms.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(36.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.FolderOpen, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
                            shape = RoundedCornerShape(22.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        ) {
                            Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center,
                                ) { Icon(Icons.Filled.Folder, null, tint = MaterialTheme.colorScheme.primary) }
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(r.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${r.online} of ${r.devices} devices online",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (busyCode == r.code) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                                else Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }

    if (joinOpen) {
        AlertDialog(
            onDismissRequest = { joinOpen = false },
            title = { Text("Join a room") },
            text = {
                OutlinedTextField(
                    value = code, onValueChange = { code = it.uppercase().trim() }, singleLine = true,
                    label = { Text("Room code") }, shape = RoundedCornerShape(14.dp),
                )
            },
            confirmButton = {
                TextButton(enabled = code.length >= 4, onClick = { joinOpen = false; enter(code) }) { Text("Join") }
            },
            dismissButton = { TextButton(onClick = { joinOpen = false }) { Text("Cancel") } },
        )
    }
}

// ───────────────────────── Inside a room ─────────────────────────

private enum class Tab(val label: String, val icon: ImageVector) {
    Files("Files", Icons.Filled.Folder),
    Devices("Devices", Icons.Filled.Computer),
    Control("Control", Icons.Filled.PowerSettingsNew),
    More("More", Icons.Filled.MoreHoriz),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoomScreen(session: RoomSession, user: User, store: Store, onExit: () -> Unit, onLogout: () -> Unit) {
    var tab by remember { mutableStateOf(Tab.Files) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(session.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold) },
                navigationIcon = { IconButton(onClick = onExit) { Icon(Icons.Filled.ArrowBack, "Back to rooms") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                Tab.values().forEach { t ->
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t },
                        icon = { Icon(t.icon, t.label) }, label = { Text(t.label) },
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                Tab.Files -> FilesTab(session, user, store)
                Tab.Devices -> DevicesTab(session, store)
                Tab.Control -> ControlTab(session, store)
                Tab.More -> MoreTab(session, user, store, onExit, onLogout)
            }
        }
    }
}

private fun size(b: Long): String = when {
    b >= 1L shl 30 -> "%.1f GB".format(b / 1073741824.0)
    b >= 1L shl 20 -> "%.1f MB".format(b / 1048576.0)
    b >= 1L shl 10 -> "%.0f KB".format(b / 1024.0)
    else -> "$b B"
}

@Composable
fun FilesTab(session: RoomSession, user: User, store: Store) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var path by remember { mutableStateOf("/") }
    var folders by remember { mutableStateOf<List<FolderRow>>(emptyList()) }
    var files by remember { mutableStateOf<List<FileRow>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var offline by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun apply(j: JSONObject) {
        val (fo, fi) = Api.filesFrom(j)
        folders = fo; files = fi
    }

    fun load() {
        scope.launch {
            loading = true; error = null
            val key = "files:${session.code}:$path"
            try {
                val j = Api.ls(session, path, user)
                cacheJson(store, key, j); apply(j); offline = false
            } catch (e: ApiException) {
                error = msg(e)
            } catch (e: Exception) {
                offline = true
                cachedJson(store, key)?.let { apply(it) } ?: run { folders = emptyList(); files = emptyList() }
            }
            loading = false
        }
    }
    LaunchedEffect(path) { load() }
    BackHandler(enabled = path != "/") { path = path.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" } }

    Column(Modifier.fillMaxSize()) {
        OfflineBanner(offline)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (path == "/") "All files" else path,
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            IconButton(onClick = { load() }) { Icon(Icons.Filled.Refresh, "Refresh") }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
        if (loading && folders.isEmpty() && files.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        } else if (folders.isEmpty() && files.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Nothing here", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(12.dp, 0.dp, 12.dp, 24.dp)) {
                items(folders) { f ->
                    ListItem(
                        headlineContent = { Text(f.name, fontWeight = FontWeight.Medium) },
                        leadingContent = { Icon(Icons.Filled.Folder, null, tint = MaterialTheme.colorScheme.primary) },
                        trailingContent = { Icon(Icons.Filled.ChevronRight, null) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable { path = f.path },
                    )
                }
                items(files) { f ->
                    ListItem(
                        headlineContent = { Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text("${size(f.size)}  ·  ${f.from}", maxLines = 1) },
                        leadingContent = { Icon(Icons.Filled.InsertDriveFile, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                        trailingContent = { Icon(Icons.Filled.Download, "Download") },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable {
                            scope.launch {
                                try {
                                    val url = Api.downloadUrl(session, f.id, user)
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                } catch (e: Exception) {
                                    error = msg(e)
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun DevicesTab(session: RoomSession, store: Store) {
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf(cachedJson(store, "devices:${session.code}")?.let { Api.devicesFrom(it) } ?: emptyList()) }
    var offline by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    fun load() {
        scope.launch {
            loading = true
            try {
                val j = Api.devices(session)
                cacheJson(store, "devices:${session.code}", j)
                devices = Api.devicesFrom(j); offline = false
            } catch (e: Exception) {
                offline = true
            }
            loading = false
        }
    }
    LaunchedEffect(Unit) { load() }
    Column(Modifier.fillMaxSize()) {
        OfflineBanner(offline)
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${devices.count { it.online }} online · ${devices.size} total", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton(onClick = { load() }) { Icon(Icons.Filled.Refresh, "Refresh") }
        }
        if (loading && devices.isEmpty()) Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        LazyColumn(contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(devices) { d ->
                Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (d.kind == "web") Icons.Filled.PhoneAndroid else Icons.Filled.Computer, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(d.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOf(d.platform, d.kind, if (d.version.isNotBlank()) "v${d.version}" else "").filter { it.isNotBlank() }.joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Box(Modifier.size(10.dp).clip(CircleShape).background(if (d.online) Color(0xFF34C759) else Color(0xFF8E8E93)))
                        Spacer(Modifier.width(8.dp))
                        Text(if (d.online) "Online" else "Offline", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
fun MoreTab(session: RoomSession, user: User, store: Store, onExit: () -> Unit, onLogout: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(shape = RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
            Column(Modifier.padding(18.dp)) {
                Text(user.nickname ?: user.username, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(user.tierLabel.ifBlank { "FileLink account" } + " plan", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Text("Room code ${session.code}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("This phone appears as \"${session.deviceName}\"", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        OutlinedButton(onClick = onExit, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(25.dp)) {
            Icon(Icons.Filled.ArrowBack, null); Spacer(Modifier.width(8.dp)); Text("Back to rooms")
        }
        OutlinedButton(onClick = onLogout, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(25.dp)) {
            Icon(Icons.Filled.Logout, null); Spacer(Modifier.width(8.dp)); Text("Log out")
        }
        Text(
            "FileLink for Android 2.0. Saved lists stay visible offline. Controlling a PC and opening files need a connection.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
