package com.filelink.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

private val COLORS = listOf("blue" to 0xFF2383FF, "green" to 0xFF12A150, "purple" to 0xFF7C5CFF, "orange" to 0xFFF07A13, "red" to 0xFFE5383B, "pink" to 0xFFE0489A)
private val KINDS = mapOf("web" to "Browser or phone", "desktop-app" to "Windows app", "cli" to "Command line", "agent" to "Agent")

@Composable
private fun Choice(name: String, value: String, enabled: Boolean, options: List<Triple<String, String, String>>, set: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
        options.forEach { (v, title, sub) ->
            val on = v == value
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.background)
                    .border(1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                    .clickable(enabled = enabled && !on) { set(v) }.padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.Medium)
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (on) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/** The same list as on the website (pcSettings.ts) and on the PC. */
private val THINGS = listOf(
    Triple("permission", "Mouse and keyboard", "Click, type and use the windows"), Triple("screen", "See the screen", "Live video and pictures"),
    Triple("commands", "Run commands", "Command Prompt, PowerShell and programs"), Triple("files", "Open files", "See and copy files and folders"),
    Triple("change", "Change files", "Save, rename, move and delete"), Triple("power", "Shut down and restart", "Also sleep, lock and sign out"),
    Triple("clipboard", "Clipboard", "Read and fill what was copied"), Triple("sound", "Microphone and speakers", "Listen, speak and play sound"),
)
private fun mayOf(s: JSONObject, k: String) = s.optString(k).ifBlank { if (k == "permission" || k == "commands" || k == "power") "ask" else "always" }

/** Everything that can be done on the PC from outside, each allowed, asked or never, and one press for all of it. */
@Composable
private fun Permissions(s: JSONObject, enabled: Boolean, set: (Map<String, String>) -> Unit) {
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    val open = THINGS.all { mayOf(s, it.first) == "always" }
    fun all(v: String) = set(THINGS.associate { it.first to v })
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("What may be done on it from outside", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
        Button(onClick = { if (!open) all("always") }, enabled = enabled, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(10.dp)) { Text(if (open) "Everything is allowed" else "Allow everything") }
        OutlinedButton(onClick = { all("ask") }, enabled = enabled, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(10.dp)) { Text("Ask for everything") }
        THINGS.forEach { (k, name, sub) ->
            val now = mayOf(s, k)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(name, fontWeight = FontWeight.Medium)
                Text(sub, style = MaterialTheme.typography.bodySmall, color = grey)
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.background).padding(3.dp)) {
                    listOf("always" to "Allow", "ask" to "Ask", "never" to "Never").forEach { (v, t) ->
                        val on = now == v; val c = MaterialTheme.colorScheme
                        Box(
                            Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(8.dp)).background(if (!on) Color.Transparent else if (v == "never") c.error else c.primary)
                                .clickable(enabled = enabled && !on, onClickLabel = "$name: $t") { set(mapOf(k to v)) },
                            contentAlignment = Alignment.Center,
                        ) { Text(t, fontWeight = FontWeight.SemiBold, color = if (!on) grey else if (v == "never") c.onError else c.onPrimary) }
                    }
                }
            }
        }
        Text("Ask: somebody says yes first. A yes for commands and shutting down counts once. What you allow can then be done by everybody in the room and by the AI assistants you connected.", style = MaterialTheme.typography.bodySmall, color = grey)
    }
}

/** Who may control this PC, what its screen shows then, its password and who is on it. The room's owner can change all of it here. */
@Composable
internal fun PcSettingsSection(session: RoomSession, pc: String, head: @Composable (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val user = remember { Api.store?.getUser() }
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    var info by remember { mutableStateOf<JSONObject?>(null) }
    var note by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var everywhere by remember { mutableStateOf(false) }
    var seen by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        try { info = Api.call("pcSettings", mapOf("target" to pc), session = session, user = user) }
        catch (e: CancellationException) { throw e } catch (e: Exception) { if (info == null) note = errText(e) to true }
    }
    LaunchedEffect(pc) { while (true) { load(); delay(20_000) } }
    fun run(action: String, fields: Map<String, Any?>) {
        busy = true; note = null
        scope.launch {
            note = try {
                val later = Api.call(action, fields, session = session, user = user).optJSONArray("later")
                seen = null
                if (later != null && later.length() > 0) "Saved. ${if (later.length() == 1) "${later.optString(0)} is off and takes it" else "${later.length()} PCs are off and take it"} when it starts." to false else "Saved." to false
            } catch (e: CancellationException) { throw e } catch (e: Exception) { errText(e) to true }
            load(); busy = false
        }
    }

    head("Settings of this PC")
    val i = info
    if (i == null) { note?.let { Text(it.first, color = grey) } ?: LoadingRow(); return }
    val may = i.optBoolean("mayChange")
    val s = i.optJSONObject("settings") ?: JSONObject()
    fun change(k: String, v: String) { s.put(k, v); run("pcSettingsSet", mapOf("targets" to listOf(pc), "settings" to mapOf(k to v))) }
    i.optJSONObject("usedBy")?.let { u ->
        Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
            Text(if (u.optBoolean("mine")) "You are using this PC now." else "${u.optString("name")} is using this PC now.", Modifier.padding(14.dp), fontWeight = FontWeight.SemiBold)
        }
    }
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            if (!may) Text("Only the owner of this room can change these. Sign in with that account.", color = grey, style = MaterialTheme.typography.bodyMedium)
            val on = may && !busy
            Permissions(s, on) { c -> c.forEach { (k, v) -> s.put(k, v) }; run("pcSettingsSet", mapOf("targets" to listOf(pc), "settings" to c)) }
            if (THINGS.any { mayOf(s, it.first) == "ask" }) Choice("Where to ask", s.optString("askOn"), on, listOf(
                Triple("both", "PC and phone", "The first answer counts"), Triple("phone", "Only my phone", "The person at the PC is not asked"), Triple("pc", "Only on the PC", "Whoever sits there decides"),
            )) { change("askOn", it) }
            Choice("When a shutdown is planned", s.optString("cancelPlan").ifEmpty { "yes" }, on, listOf(
                Triple("yes", "The person can stop it", "The warning on the PC has a button for it"), Triple("no", "Only you can stop it", "No button on the PC, and it checks every 30 seconds"),
            )) { change("cancelPlan", it) }
            Choice("Coloured screen while it is used from outside", s.optString("cover"), on, listOf(
                Triple("all", "For everybody", "An AI or a person"), Triple("ai", "Only for an AI", "Not when a person uses it"), Triple("off", "Never", "The screen stays as it is"),
            )) { change("cover", it) }
            if (s.optString("cover") != "off") Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Colour", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    COLORS.forEach { (n, c) ->
                        val now = s.optString("color") == n
                        Box(
                            Modifier.size(44.dp).border(if (now) 3.dp else 0.dp, if (now) MaterialTheme.colorScheme.onSurface else Color.Transparent, CircleShape)
                                .padding(5.dp).clip(CircleShape).background(Color(c)).clickable(enabled = on && !now, onClickLabel = n) { change("color", n) },
                            contentAlignment = Alignment.Center,
                        ) { if (now) Icon(Icons.Filled.Check, n, tint = Color.White, modifier = Modifier.size(20.dp)) }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val locked = i.optBoolean("locked")
                Text("Password on this PC", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                Text(
                    if (locked) "On. These settings can only be changed on the PC with the password. You can always change them here."
                    else "Off. Whoever sits at the PC can change these settings. Set a password so students cannot.",
                    color = grey, style = MaterialTheme.typography.bodyMedium,
                )
                if (may && locked) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(seen ?: "••••••••", Modifier.weight(1f), fontFamily = FontFamily.Monospace)
                    TextButton(onClick = {
                        if (seen != null) seen = null
                        else scope.launch {
                            try {
                                val a = Api.call("pcPasswords", user = user).optJSONArray("passwords")
                                val p = (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }.firstOrNull { it.optString("device") == pc && it.optString("code") == session.code }
                                seen = p?.optString("password")?.ifBlank { null } ?: "Set a new one"
                            } catch (e: CancellationException) { throw e } catch (e: Exception) { note = errText(e) to true }
                        }
                    }) { Text(if (seen == null) "Show" else "Hide") }
                    TextButton(enabled = on, onClick = { run("pcPasswordSet", mapOf("targets" to listOf(pc), "password" to JSONObject.NULL)) }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                }
                if (may && locked) {
                    val wait = i.optInt("waiting")
                    if (wait > 0) Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Somebody typed a wrong password. The PC waits ${if (wait < 60) "$wait seconds" else "${(wait + 59) / 60} min"}.")
                            Button(enabled = on, onClick = { run("pcTriesClear", mapOf("targets" to listOf(pc))) }, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(10.dp)) { Text("End the wait") }
                        }
                    }
                    val waits = s.optString("tries") != "off"
                    Row(Modifier.fillMaxWidth().clickable(enabled = on) { change("tries", if (waits) "off" else "wait") }, verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Wait after wrong passwords", fontWeight = FontWeight.Medium)
                            Text(
                                if (waits) "30 seconds after 3 wrong ones, then 1 minute, then 30 minutes from the fifth on. A right password never counts."
                                else "Off. Anybody at the PC can go on guessing, so use a longer password.",
                                color = grey, style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Spacer(Modifier.width(12.dp)); Switch(waits, { change("tries", if (it) "wait" else "off") }, enabled = on)
                    }
                }
                if (may) {
                    OutlinedTextField(password, { password = it.take(64) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(if (locked) "New password" else "Password, 4 or more characters") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(10.dp))
                    Row(Modifier.fillMaxWidth().clickable { everywhere = !everywhere }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(everywhere, { everywhere = it }); Text("The same password for every PC in this room", style = MaterialTheme.typography.bodyMedium)
                    }
                    Button(enabled = on && password.trim().length >= 4, modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(10.dp), onClick = {
                        run("pcPasswordSet", (if (everywhere) mapOf("all" to true) else mapOf("targets" to listOf(pc))) + ("password" to password)); password = ""
                    }) { Text(if (locked) "Change password" else "Set password") }
                    Text("Do not use the password of your account here.", color = grey, style = MaterialTheme.typography.bodySmall)
                }
            }
            note?.let { (t, bad) -> Text(t, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold) }
        }
    }

    head("Who uses this PC")
    val accounts = i.optJSONArray("accounts")
    val here = (0 until (accounts?.length() ?: 0)).count { accounts!!.getJSONObject(it).optBoolean("now") }
    val reach = i.optJSONArray("people")?.length() ?: 0
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf("${accounts?.length() ?: 0}" to "accounts used it", "$here" to "signed in now", "$reach" to "connected now").forEach { (n, t) ->
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.weight(1f)) {
                Column(Modifier.padding(12.dp)) { Text(n, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold); Text(t, style = MaterialTheme.typography.bodySmall, color = grey) }
            }
        }
    }
    if (accounts == null || accounts.length() == 0) Text("No account has signed in on it since this list started.", color = grey)
    else for (n in 0 until accounts.length()) {
        val a = accounts.getJSONObject(n)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            UserFace(a.optString("name"), remember(a.optString("picture")) { if (a.isNull("picture")) null else pictureOf(a.optString("picture")) }, 40.dp)
            Column(Modifier.weight(1f)) {
                Text(a.optString("name"), fontWeight = FontWeight.SemiBold)
                Text(if (a.optBoolean("now")) "Signed in now" else "Last here " + a.optString("lastSeen").take(16).replace('T', ' '), color = grey, style = MaterialTheme.typography.bodySmall)
            }
            if (a.optBoolean("now")) Box(Modifier.size(10.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
        }
    }
    val people = i.optJSONArray("people")
    if (people != null && people.length() > 0) Text(
        "${people.length()} ${if (people.length() == 1) "device" else "devices"} online can reach it: " +
            (0 until people.length()).joinToString { people.getJSONObject(it).let { p -> "${p.optString("name")} (${KINDS[p.optString("kind")] ?: "PC"})" } },
        color = grey, style = MaterialTheme.typography.bodyMedium,
    )
}

/** Every PC of this account that has a password, with it. */
@Composable
internal fun PcPasswordsPage(user: User) {
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    val clip = LocalClipboardManager.current
    var list by remember { mutableStateOf<List<JSONObject>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        try { val a = Api.call("pcPasswords", user = user).optJSONArray("passwords"); list = (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) } }
        catch (e: CancellationException) { throw e } catch (e: Exception) { problem = errText(e) }
    }
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        val l = list
        if (l == null) { if (problem == null) LoadingRow(); return@Column }
        if (l.isEmpty()) Text("No PC has a password yet. Open Devices, choose a PC and set one: then nobody at that PC can change its settings without it.", color = grey)
        l.forEach { p ->
            val id = p.optString("id"); val word = p.optString("password").ifBlank { "Set a new one" }
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(p.optString("device"), fontWeight = FontWeight.SemiBold)
                        Text(p.optString("room"), color = grey, style = MaterialTheme.typography.bodySmall)
                        Text(if (open == id) word else "••••••••", fontFamily = FontFamily.Monospace)
                    }
                    IconButton(onClick = { open = if (open == id) null else id }) { Icon(if (open == id) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, if (open == id) "Hide password" else "Show password") }
                    IconButton(onClick = { clip.setText(AnnotatedString(word)) }) { Icon(Icons.Filled.ContentCopy, "Copy password") }
                }
            }
        }
    }
}

/** "Claude wants to control LAB-PC-04", while the app is open. Outside the app the same comes as a notification (Notify.kt). */
@Composable
fun PcAskWatch(store: Store) {
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var ask by remember { mutableStateOf<JSONObject?>(null) }
    var note by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            store.getUser()?.let { u ->
                try { ask = Api.call("pcAsks", user = u, readTimeoutMs = 15_000).optJSONArray("asks")?.optJSONObject(0) }
                catch (e: CancellationException) { throw e } catch (_: Exception) { }
            }
            delay(8_000)
        }
    }
    val a = ask ?: return
    val control = a.optString("kind") != "question" && a.optString("kind") != "ask"; val join = a.optString("kind") == "join"
    fun answer(yes: Boolean) {
        val u = store.getUser() ?: return
        scope.launch {
            try { Api.call("pcAskAnswer", mapOf("id" to a.optString("id"), "yes" to yes, "note" to note.trim()), user = u); ask = null; note = ""; problem = null; Notifier.cancel(ctx, a.optString("id")) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { problem = errText(e) }
        }
    }
    AlertDialog(
        onDismissRequest = { ask = null },
        title = { Text(if (join) "${a.optString("who")} wants to connect" else if (control) "${a.optString("who")} wants to control ${a.optString("device")}" else "${a.optString("who")} asks, on ${a.optString("device")}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                a.optString("text").ifBlank { null }?.let { Text(it) }
                if (!join) OutlinedTextField(note, { note = it.take(500) }, Modifier.fillMaxWidth(), label = { Text("Write something back (optional)") }, shape = RoundedCornerShape(10.dp))
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { Button(onClick = { answer(true) }) { Text(if (control) "Allow" else "Yes") } },
        dismissButton = { TextButton(onClick = { answer(false) }) { Text(if (control) "Don't allow" else "No") } },
    )
}
