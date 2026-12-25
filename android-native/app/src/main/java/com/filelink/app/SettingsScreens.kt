package com.filelink.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

// ───────────────────────── Page content (Help, Privacy, Terms) ─────────────────────────
// The text ships inside the app, so these pages open with no connection. When the phone is online the
// newest text is downloaded from the FileLink site and saved; the saved copy is used from then on.

object Content {
    fun load(ctx: Context, store: Store): JSONObject {
        val saved = store.cacheGet("content")?.let { runCatching { JSONObject(it) }.getOrNull() }
        val bundled = runCatching {
            JSONObject(ctx.assets.open("content.json").bufferedReader().use { it.readText() })
        }.getOrNull()
        return when {
            saved != null && (bundled == null || saved.optInt("version") >= bundled.optInt("version")) -> saved
            bundled != null -> bundled
            else -> JSONObject()
        }
    }

    /** The text that came with the app: used for pages an older downloaded copy does not have. */
    fun bundled(ctx: Context): JSONObject? = runCatching { JSONObject(ctx.assets.open("content.json").bufferedReader().use { it.readText() }) }.getOrNull()

    /** Downloads the newest text. Returns it when it is valid, otherwise null. */
    suspend fun refresh(store: Store): JSONObject? = withContext(Dispatchers.IO) {
        for (site in Api.sites) {
            try {
                val c = URL("$site/app-content.json").openConnection() as HttpURLConnection
                c.connectTimeout = 8_000; c.readTimeout = 10_000
                val text = c.inputStream.bufferedReader().use { it.readText() }.trim()
                c.disconnect()
                if (!text.startsWith("{")) continue
                val j = JSONObject(text)
                if (j.has("privacy") && j.has("terms") && j.has("help")) {
                    store.cachePut("content", text)
                    return@withContext j
                }
            } catch (_: Exception) {
            }
        }
        null
    }
}

internal fun open(ctx: Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
internal fun Row3(icon: ImageVector, title: String, sub: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title, fontWeight = FontWeight.Medium) },
        supportingContent = if (sub.isNotBlank()) ({ Text(sub) }) else null,
        leadingContent = { IconSpot(icon) },
        trailingContent = { Icon(Icons.Filled.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
        colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
internal fun Group(content: @Composable ColumnScope.() -> Unit) {
    Card(
        shape = RoundedCornerShape(8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) { Column(content = content) }
}

// ───────────────────────── Settings ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    user: User, store: Store, known: List<RoomRow>, onClose: () -> Unit, onLogout: () -> Unit, onTheme: () -> Unit,
    onUser: (User) -> Unit = {}, onRoomsChanged: () -> Unit = {}, startPage: String? = null,
) {
    val ctx = LocalContext.current
    var page by remember { mutableStateOf<String?>(startPage) }
    var content by remember { mutableStateOf(Content.load(ctx, store)) }
    LaunchedEffect(Unit) { Content.refresh(store)?.let { content = it } }

    // Asked here, because Settings also opens from inside a room, where the list of rooms is not at hand.
    var rooms by remember(known) { mutableStateOf(known) }
    var again by remember { mutableIntStateOf(0) }
    LaunchedEffect(again, page) { runCatching { rooms = Api.myRooms(user) } }

    BackHandler { if (page != null) page = null else onClose() }
    val title = when (page) {
        "profile" -> "Profile"; "plans" -> "Plans & pricing"; "rooms" -> "Rooms"; "connectors" -> "Connectors"; "pcpasswords" -> "PC passwords"; "aiproviders" -> "AI providers"
        "appearance" -> "Appearance"; "help" -> "Help"; "privacy" -> "Privacy Policy"; "terms" -> "Terms of Service"
        "refunds" -> "Refund Policy"; "cookies" -> "Cookie Policy"; "delete-data" -> "Delete my data"
        "about" -> "About"; else -> "Settings"
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(title, fontWeight = FontWeight.SemiBold) },
                navigationIcon = { IconButton(onClick = { if (page != null) page = null else onClose() }) { Icon(Icons.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (page) {
                // Read from the database each time it is opened, so a change made on the website or a PC is here too.
                null -> LoadGate(user, onUser, "settings") { Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Group {
                        ListItem(
                            headlineContent = { Text(user.nickname ?: user.username, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium) },
                            supportingContent = { Text("@${user.username}") },
                            leadingContent = { UserFace(user, 44.dp) },
                            trailingContent = {
                                Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                                    Text(user.tierLabel.ifBlank { "Free" }, Modifier.padding(horizontal = 12.dp, vertical = 5.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
                                }
                            },
                            colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                        )
                    }
                    Group {
                        Row3(Icons.Filled.Person, "Profile", user.nickname ?: user.username) { page = "profile" }
                        Row3(Icons.Filled.CreditCard, "Plans & pricing", "${user.tierLabel.ifBlank { "Free" }} plan") { page = "plans" }
                    }
                    Group {
                        Row3(Icons.Filled.MeetingRoom, "Rooms", if (rooms.size == 1) "1 room" else "${rooms.size} rooms") { page = "rooms" }
                        Row3(Icons.Filled.Key, "PC passwords", "Unlock the settings on your PCs") { page = "pcpasswords" }
                        Row3(OwnIcons.Plug, "Connectors", "Links for AI assistants") { page = "connectors" }
                        Row3(OwnIcons.AiKey, "AI providers", "Your own keys, next one used when credit ends") { page = "aiproviders" }
                    }
                    Group {
                        var autoUp by remember { mutableStateOf(Updater.auto()) }
                        ListItem(
                            headlineContent = { Text("Update automatically") },
                            supportingContent = { Text("Download new versions and open the installer") },
                            leadingContent = { Icon(Icons.Filled.SystemUpdate, null) },
                            trailingContent = { Switch(autoUp, { autoUp = it; Updater.setAuto(it) }) },
                            colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                        )
                    }
                    Group {
                        Row3(Icons.Filled.DarkMode, "Appearance", when (store.theme()) { "dark" -> "Dark"; "light" -> "Light"; else -> "Follow the phone" }) { page = "appearance" }
                    }
                    Group {
                        Row3(Icons.Filled.HelpOutline, "Help", "Questions and contact") { page = "help" }
                        Row3(Icons.Filled.PrivacyTip, "Privacy Policy", "") { page = "privacy" }
                        Row3(Icons.Filled.Description, "Terms of Service", "") { page = "terms" }
                        Row3(Icons.Filled.Payments, "Refund Policy", "") { page = "refunds" }
                        Row3(Icons.Filled.Cookie, "Cookie Policy", "") { page = "cookies" }
                        Row3(Icons.Filled.DeleteForever, "Delete my data", "How to remove your account and files") { page = "delete-data" }
                        Row3(Icons.Filled.Info, "About", "FileLink for Android") { page = "about" }
                    }
                    OutlinedButton(onClick = onLogout, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(8.dp)) {
                        Icon(Icons.Filled.Logout, null); Spacer(Modifier.width(8.dp)); Text("Log out")
                    }
                } }
                "profile" -> LoadGate(user, onUser, "profile") { ProfilePage(user, onUser, onLogout) }
                "plans" -> LoadGate(user, onUser, "plans") { PlansPage(user, onUser) }
                "rooms" -> LoadGate(user, onUser, "rooms") { RoomsManagePage(user, rooms) { again++; onRoomsChanged() } }
                "pcpasswords" -> Column(Modifier.verticalScroll(rememberScrollState())) { PcPasswordsPage(user) }
                "connectors" -> LoadGate(user, onUser, "connectors") { ConnectorsPage(user) }
                "aiproviders" -> AiProvidersPage(user)
                "appearance" -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    var cur by remember { mutableStateOf(store.theme()) }
                    listOf("system" to "Follow the phone", "dark" to "Dark", "light" to "Light").forEach { (k, label) ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (cur == k) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth().clickable { cur = k; store.setTheme(k); onTheme() },
                        ) {
                            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = cur == k, onClick = { cur = k; store.setTheme(k); onTheme() })
                                Text(label, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
                "help" -> HelpPage(content.optJSONObject("help"))
                "privacy" -> LegalPage(content.optJSONObject("privacy"))
                "terms" -> LegalPage(content.optJSONObject("terms"))
                "refunds", "cookies", "delete-data" -> LegalPage(content.optJSONObject(page!!) ?: Content.bundled(ctx)?.optJSONObject(page!!))
                "about" -> AboutPage()
            }
        }
    }
}

@Composable
private fun InfoPage(rows: List<Pair<String, String>>, note: String) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Group {
            rows.forEach { (k, v) ->
                ListItem(
                    headlineContent = { Text(k, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    trailingContent = { Text(v, fontWeight = FontWeight.Medium) },
                    colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                )
            }
        }
        Text(note, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun LazyList(rows: List<Pair<String, String>>) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (rows.isEmpty()) Text("Nothing here yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        rows.forEach { (a, b) ->
            Group {
                ListItem(
                    headlineContent = { Text(a, fontWeight = FontWeight.SemiBold) },
                    supportingContent = { Text(b) },
                    leadingContent = { Icon(Icons.Filled.MeetingRoom, null, tint = MaterialTheme.colorScheme.primary) },
                    colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                )
            }
        }
    }
}

@Composable
private fun HelpPage(help: JSONObject?) {
    val ctx = LocalContext.current
    val faq = help?.optJSONArray("faq") ?: JSONArray()
    val email = help?.optString("email").orEmpty().ifBlank { "hubeybzeynu@gmail.com" }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Quick answers to common questions.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (i in 0 until faq.length()) {
            val f = faq.getJSONObject(i)
            var open by remember { mutableStateOf(false) }
            Surface(
                shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth().animateContentSize().clickable { open = !open },
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(f.optString("q"), Modifier.weight(1f), fontWeight = FontWeight.Medium)
                        Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null)
                    }
                    if (open) {
                        Spacer(Modifier.height(8.dp))
                        Text(f.optString("a"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
        Button(
            onClick = { open(ctx, "mailto:$email") }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(8.dp),
        ) { Icon(Icons.Filled.Email, null); Spacer(Modifier.width(8.dp)); Text("Still stuck? Email $email") }
    }
}

/** A legal page over the sign-in screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LegalOverlay(key: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    BackHandler { onClose() }
    Scaffold(topBar = {
        TopAppBar(title = { Text(LEGAL_PAGES.firstOrNull { it.first == key }?.second ?: "FileLink", fontWeight = FontWeight.SemiBold) },
            navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Filled.ArrowBack, "Back") } })
    }) { pad -> Box(Modifier.padding(pad)) { LegalPage(Content.bundled(ctx)?.optJSONObject(key)) } }
}

@Composable
private fun LegalPage(page: JSONObject?) {
    if (page == null) { Text("This page is not available right now.", Modifier.padding(16.dp)); return }
    val secs = page.optJSONArray("sections") ?: JSONArray()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Updated ${page.optString("updated")}", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        for (i in 0 until secs.length()) {
            val s = secs.getJSONObject(i)
            Spacer(Modifier.height(6.dp))
            Text(s.optString("h"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            val items = s.optJSONArray("items") ?: JSONArray()
            for (k in 0 until items.length()) {
                val it = items.getJSONObject(k)
                if (it.optString("t") == "b") {
                    Row { Text("•  "); Text(it.optString("x"), color = MaterialTheme.colorScheme.onSurface) }
                } else Text(it.optString("x"))
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun AboutPage() {
    val ctx = LocalContext.current
    val ver = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "2.0" }
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Spacer(Modifier.height(20.dp))
        FileLinkLogo(96.dp)
        Text("FileLink", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("Version $ver", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            "Your files and your PCs, together in one private room. Browse files, see your devices and control a PC from your phone.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        UpdateChecker()
        OutlinedButton(onClick = { open(ctx, Api.sites.first()) }, shape = RoundedCornerShape(8.dp)) { Text("Open the website") }
        OutlinedButton(onClick = { open(ctx, "mailto:hubeybzeynu@gmail.com") }, shape = RoundedCornerShape(8.dp)) { Text("Contact support") }
    }
}
