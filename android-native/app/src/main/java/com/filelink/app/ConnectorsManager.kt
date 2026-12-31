package com.filelink.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private val LEVELS = listOf("read" to "View only", "files" to "Files", "control" to "Full control")
private val CLIENTS = listOf("claude" to "Claude", "chatgpt" to "ChatGPT", "cursor" to "Cursor", "other" to "Other")
private fun levelRank(l: String) = LEVELS.indexOfFirst { it.first == l }.coerceAtLeast(0)

private fun copy(ctx: Context, label: String, text: String) {
    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun ago(iso: String?): String =
    if (iso.isNullOrBlank() || iso == "null") "never used" else "used " + iso.take(16).replace('T', ' ')

@Composable
fun ConnectorsPage(user: User) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var approvals by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var err by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf<String?>(null) }
    var create by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf<Pair<String, String>?>(null) } // name to url (shown once)
    var usageFor by remember { mutableStateOf<JSONObject?>(null) }
    var usage by remember { mutableStateOf<JSONObject?>(null) }
    var detailFor by remember { mutableStateOf<JSONObject?>(null) }
    var detail by remember { mutableStateOf<JSONObject?>(null) }
    var confirm by remember { mutableStateOf<Triple<String, JSONObject, String>?>(null) }

    fun load() {
        scope.launch {
            try {
                data = Api.call("connectorList", user = user); err = null
                val a = runCatching { Api.call("connectorApprovals", user = user).optJSONArray("approvals") }.getOrNull() ?: JSONArray()
                approvals = (0 until a.length()).map { a.getJSONObject(it) }
            } catch (e: Exception) { err = errText(e) }
        }
    }
    LaunchedEffect(Unit) { load() }

    val plan = data?.optJSONObject("plan")
    val links = data?.optJSONArray("links") ?: JSONArray()
    val tier = plan?.optString("tier", "free") ?: "free"
    val maxLevel = plan?.optString("level", "read") ?: "read"
    val maxCount = plan?.optInt("maxConnectors", 1) ?: 1
    val activeCount = (0 until links.length()).count { !links.getJSONObject(it).optBoolean("revoked") }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Connectors give an AI assistant such as Claude, ChatGPT or Cursor access to your rooms. Paste the link into the assistant's connector settings.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        note?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        if (data == null && err == null) LoadingRow()
        if (data?.optBoolean("needsMigration") == true) {
            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.errorContainer) {
                Text("Connectors are not set up on this server yet. The site owner has to finish a database update.", Modifier.padding(14.dp), color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }

        if (plan != null) {
            Group {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Your connector allowance", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                            Text(tier.replaceFirstChar { it.uppercase() }, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                    Text("$activeCount of $maxCount connectors · ${LEVELS.first { it.first == maxLevel }.second}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val per = if (plan.isNull("callsPerDay")) null else plan.optInt("callsPerDay")
                    val today = plan.optInt("callsToday")
                    Text(if (per == null) "$today AI calls today · unlimited" else "$today of $per AI calls today", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (per != null && per > 0) LinearProgressIndicator(progress = { (today.toFloat() / per).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    if (plan.optBoolean("basicOnly")) Text("Free includes a basic view-only connector. Pro adds files and full control.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }

        if (approvals.isNotEmpty()) {
            Text("Waiting for your OK", fontWeight = FontWeight.SemiBold)
            approvals.forEach { a ->
                Group {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("${a.optString("connector")} wants to run ${a.optString("tool")}", fontWeight = FontWeight.Medium)
                        Text(a.optString("summary"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { scope.launch { runCatching { Api.call("connectorDecide", mapOf("id" to a.optString("id"), "approve" to true), user = user) }; load() } }) { Text("Allow") }
                            OutlinedButton(onClick = { scope.launch { runCatching { Api.call("connectorDecide", mapOf("id" to a.optString("id"), "approve" to false), user = user) }; load() } }) { Text("Deny") }
                        }
                    }
                }
            }
        }

        Button(onClick = { create = true }, enabled = data != null && data?.optBoolean("needsMigration") != true && activeCount < maxCount, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(8.dp)) {
            Icon(Icons.Filled.Add, null); Spacer(Modifier.width(8.dp)); Text("New connector")
        }
        if (data != null && activeCount >= maxCount) Text("You reached the connector limit of your plan. Delete one, or upgrade.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        for (i in 0 until links.length()) {
            val l = links.getJSONObject(i)
            val revoked = l.optBoolean("revoked"); val expired = l.optBoolean("expired")
            val state = when { revoked -> "Turned off"; expired -> "Expired"; else -> "Active" }
            var open by remember(l.optString("id")) { mutableStateOf(false) }
            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().animateContentSize()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Icon(OwnIcons.Plug, null, tint = if (state == "Active") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(l.optString("name", "Connector"), fontWeight = FontWeight.SemiBold)
                            Text("$state · ${LEVELS.firstOrNull { it.first == l.optString("scope") }?.second ?: l.optString("scope")} · ${ago(l.optString("lastUsedAt"))} · …${l.optString("hint")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { open = !open }) { Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, "Details") }
                    }
                    if (open) {
                        val id = l.optString("id")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Ask me before risky actions", Modifier.weight(1f))
                            Switch(checked = l.optBoolean("requireApproval"), enabled = !revoked, onCheckedChange = { v ->
                                scope.launch { working = "Saving approval setting…"; note = try { Api.call("connectorUpdate", mapOf("id" to id, "requireApproval" to v), user = user); load(); null } catch (e: Exception) { errText(e) }; working = null }
                            })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Block deleting and power actions", Modifier.weight(1f))
                            Switch(checked = l.optBoolean("blockDestructive"), enabled = !revoked, onCheckedChange = { v ->
                                scope.launch { working = "Saving protection setting…"; note = try { Api.call("connectorUpdate", mapOf("id" to id, "blockDestructive" to v), user = user); load(); null } catch (e: Exception) { errText(e) }; working = null }
                            })
                        }
                        if (!revoked) {
                            Text("Permission", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                LEVELS.forEach { (k, label) ->
                                    FilterChip(selected = l.optString("scope") == k, enabled = levelRank(k) <= levelRank(maxLevel), onClick = {
                                        scope.launch { note = try { Api.call("connectorUpdate", mapOf("id" to id, "scope" to k), user = user); load(); null } catch (e: Exception) { errText(e) } }
                                    }, label = { Text(label) })
                                }
                            }
                        }
                        if (!revoked) ToolSwitches(l, data?.optJSONArray("catalog") ?: JSONArray()) { tools ->
                            scope.launch { note = try { Api.call("connectorUpdate", mapOf("id" to id, "tools" to tools), user = user); load(); null } catch (e: Exception) { errText(e) } }
                        }
                        Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AssistChip(onClick = {
                                usageFor = l; usage = null
                                scope.launch { usage = try { Api.call("connectorUsage", mapOf("id" to id), user = user) } catch (e: Exception) { JSONObject().put("error", errText(e)) } }
                            }, label = { Text("Usage") }, leadingIcon = { Icon(Icons.Filled.BarChart, null, Modifier.size(18.dp)) })
                            if (!revoked) AssistChip(onClick = { confirm = Triple("rotate", l, "The connector stays, with a new link. The old link stops working at once, so paste the new one into your assistant.") }, label = { Text("Change link") }, leadingIcon = { Icon(Icons.Filled.Autorenew, null, Modifier.size(18.dp)) })
                            AssistChip(onClick = { confirm = Triple("delete", l, "The link stops working at once, and the connector goes from this list.") }, label = { Text("Delete") }, leadingIcon = { Icon(Icons.Filled.Delete, null, Modifier.size(18.dp)) })
                        }
                        Text(if (revoked) "This link was turned off. Delete it, or make a new connector." else "Change link: the connector stays, the old link stops working. Delete: the connector is gone.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    if (create) CreateConnectorDialog(maxLevel, onDismiss = { create = false }) { name, client, level, days ->
        create = false
        scope.launch {
            working = "Creating the connector…"
            try {
                val f = mutableMapOf<String, Any?>("name" to name, "client" to client, "scope" to level)
                if (days > 0) f["expiresInDays"] = days
                val j = Api.call("connectorCreate", f, user = user)
                shown = name to j.optString("url"); load()
            } catch (e: Exception) { note = errText(e) }
            working = null
        }
    }

    working?.let { BusyDialog(it) { working = null } }
    shown?.let { (name, url) ->
        LinkDialog(name, url, onCopy = { copy(ctx, "FileLink connector", url) }) { shown = null }
    }

    confirm?.let { (kind, l, msgText) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (kind == "rotate") "Change the link of ${l.optString("name")}?" else "Delete ${l.optString("name")}?") }, text = { Text(msgText) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    val id = l.optString("id")
                    scope.launch {
                        working = when (kind) { "rotate" -> "Making a new link…"; else -> "Deleting…" }
                        try {
                            when (kind) {
                                "rotate" -> { val j = Api.call("connectorRotate", mapOf("id" to id), user = user); shown = l.optString("name") to j.optString("url") }
                                else -> { Api.call("connectorDelete", mapOf("id" to id), user = user); note = "Deleted" }
                            }
                            load()
                        } catch (e: Exception) { note = errText(e) }
                        working = null
                    }
                }) { Text(if (kind == "rotate") "Change link" else "Delete", color = if (kind == "rotate") Color.Unspecified else MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }

    usageFor?.let { l ->
        AlertDialog(
            onDismissRequest = { usageFor = null; usage = null },
            title = { Text("Usage · ${l.optString("name")}") },
            text = {
                val u = usage
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    when {
                        u == null -> LoadingRow()
                        u.has("error") -> Text(u.optString("error"), color = MaterialTheme.colorScheme.error)
                        u.optBoolean("needsMigration") -> Text("Usage tracking is not set up on this server yet.")
                        else -> {
                            Text("${u.optInt("total")} calls in total · ${u.optInt("failed")} failed")
                            Text("${u.optInt("last24h")} in the last 24 hours · ${u.optInt("last7d")} in 7 days")
                            Text("${u.optDouble("shareOfAll")}% of all your connector calls")
                            val bt = u.optJSONArray("byTool") ?: JSONArray()
                            Text("${u.optInt("last30d")} in 30 days · ${u.optInt("failed7d")} failed this week", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (bt.length() > 0) Text("Most used tools", fontWeight = FontWeight.SemiBold)
                            for (i in 0 until bt.length()) { val t = bt.getJSONObject(i); Text("${t.optString("tool")} · ${t.optInt("count")} (${t.optDouble("percent")}%)", style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { usageFor = null; usage = null }) { Text("Close") } },
            dismissButton = {
                if (usage != null && !usage!!.has("error") && !usage!!.optBoolean("needsMigration")) TextButton(onClick = { detailFor = l; detail = usage; usageFor = null; usage = null }) { Text("More detail") }
            },
        )
    }

    detailFor?.let { l -> detail?.let { u -> UsageDetailScreen(l.optString("name"), u) { detailFor = null; detail = null } } }
}

/** Every tool of a connector with its own switch. [save] gets the tools that stay on, or null when all are on. */
@Composable
private fun ToolSwitches(link: JSONObject, catalog: JSONArray, save: (List<String>?) -> Unit) {
    val rank = levelRank(link.optString("scope"))
    val block = link.optBoolean("blockDestructive")
    val all = (0 until catalog.length()).map { catalog.getJSONObject(it) }
        .filter { levelRank(it.optString("level")) <= rank && !(block && it.optBoolean("destructive")) }.map { it.optString("name") }
    if (all.isEmpty()) return
    val chosen = link.optJSONArray("allowedTools")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }
    var off by remember(link.toString()) { mutableStateOf(if (chosen == null) emptySet() else all.filterNot { it in chosen }.toSet()) }
    var open by remember(link.optString("id")) { mutableStateOf(false) }
    var changed by remember(link.toString()) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { open = !open }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Tools", Modifier.weight(1f))
        Text("${all.size - off.size} of ${all.size} on", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, if (open) "Hide the tools" else "Show the tools")
    }
    if (!open) return
    all.forEach { t ->
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t.replace('_', ' ').replaceFirstChar { it.uppercase() }, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(checked = t !in off, onCheckedChange = { on -> off = if (on) off - t else off + t; changed = true })
        }
    }
    if (off.size == all.size) Text("Leave at least one tool on, or delete the connector.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    Button(enabled = changed && off.size < all.size, onClick = { save(if (off.isEmpty()) null else all.filterNot { it in off }) }, modifier = Modifier.fillMaxWidth().height(48.dp)) { Text("Save the tools") }
}

/** The new link: a box with the link on one line, one big button, and what to do next. */
@Composable
private fun LinkDialog(name: String, url: String, onCopy: () -> Unit, onDone: () -> Unit) {
    var copied by remember { mutableStateOf(false) }
    androidx.compose.ui.window.Dialog(onDismissRequest = {}) {
        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(22.dp).verticalScroll(rememberScrollState())) {
                Text("The link for $name", fontSize = 22.sp, lineHeight = 27.sp, fontWeight = FontWeight.ExtraBold)
                Spacer(Modifier.height(6.dp))
                Text("It is shown only once. Whoever has it can use this connector, so keep it to yourself.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(16.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.background)
                        .border(1.dp, if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        .clickable { onCopy(); copied = true }.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Link, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(10.dp))
                    Text(url.removePrefix("https://"), fontFamily = FontFamily.Monospace, fontSize = 14.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(10.dp))
                Button(onClick = { onCopy(); copied = true }, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                    Icon(if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text(if (copied) "Copied" else "Copy link", fontSize = 16.sp)
                }
                Spacer(Modifier.height(18.dp))
                listOf("In Claude, open Settings, then Connectors", "Choose Add custom connector and paste the link", "Ask for something in a chat. It happens on your PC").forEachIndexed { i, t ->
                    Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(24.dp).clip(androidx.compose.foundation.shape.CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) { Text("${i + 1}", fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                        Spacer(Modifier.width(10.dp)); Text(t, fontSize = 15.sp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = onDone, modifier = Modifier.align(Alignment.End)) { Text("Done") }
            }
        }
    }
}

@Composable
private fun CreateConnectorDialog(maxLevel: String, onDismiss: () -> Unit, onCreate: (String, String, String, Int) -> Unit) {
    var name by remember { mutableStateOf("") }
    var client by remember { mutableStateOf("claude") }
    var view by remember { mutableStateOf(true) }
    var files by remember { mutableStateOf(false) }
    var control by remember { mutableStateOf(false) }
    var days by remember { mutableStateOf(0) }
    var custom by remember { mutableStateOf(false) }
    var customText by remember { mutableStateOf("") }
    val level = if (control) "control" else if (files) "files" else "read"
    val allowFiles = levelRank("files") <= levelRank(maxLevel)
    val allowControl = levelRank("control") <= levelRank(maxLevel)
    val customDays = customText.toIntOrNull()
    val valid = !custom || (customDays != null && customDays in 1..3650)

    @Composable
    fun Perm(label: String, sub: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked, onChange, enabled = enabled)
            Column(Modifier.weight(1f)) {
                Text(label, fontWeight = FontWeight.Medium)
                Text(if (enabled || checked) sub else "$sub (needs a higher plan)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New connector") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it.take(60) }, singleLine = true, label = { Text("Name (optional)") }, shape = RoundedCornerShape(8.dp))
                Text("Assistant", style = MaterialTheme.typography.labelMedium)
                Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CLIENTS.forEach { (k, l) -> FilterChip(client == k, { client = k }, label = { Text(l) }) }
                }
                Text("Permissions", style = MaterialTheme.typography.labelMedium)
                Perm("View", "See rooms, devices and files. Always on", true, false) { }
                Perm("Files", "Copy, send and manage files", files || control, allowFiles) { v -> files = v; if (!v) control = false }
                Perm("Full control", "Run commands, power and input", control, allowControl) { v -> control = v; if (v) files = true }
                Text("Expires", style = MaterialTheme.typography.labelMedium)
                Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "Never", 7 to "7 days", 30 to "30 days", 90 to "90 days").forEach { (d, l) ->
                        FilterChip(!custom && days == d, { custom = false; days = d }, label = { Text(l) })
                    }
                    FilterChip(custom, { custom = true }, label = { Text("Custom") })
                }
                if (custom) {
                    OutlinedTextField(
                        customText, { customText = it.filter { c -> c.isDigit() }.take(4) }, singleLine = true, label = { Text("Days until it expires") },
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                        isError = customText.isNotEmpty() && !valid, supportingText = { Text("1 to 3650 days") }, shape = RoundedCornerShape(8.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid && (!custom || customText.isNotEmpty()), onClick = {
                onCreate(name.trim().ifBlank { CLIENTS.first { it.first == client }.second }, client, level, if (custom) (customDays ?: 0) else days)
            }) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Full-screen "More detail": calls per day for the last 7 or 30 days, with failures. */
@Composable
private fun UsageDetailScreen(name: String, u: JSONObject, onClose: () -> Unit) {
    var range by remember { mutableStateOf(7) }
    val daily = u.optJSONArray("daily") ?: JSONArray()
    val all = (0 until daily.length()).map { daily.getJSONObject(it) }
    val days = all.takeLast(range)
    val peak = (days.maxOfOrNull { it.optInt("total") } ?: 1).coerceAtLeast(1)
    val total = (if (range == 7) u.optInt("last7d") else u.optInt("last30d")).let { if (it == 0 && u.optInt("total") > 0 && range == 30) u.optInt("total") else it }
    val failed = (if (range == 7) u.optInt("failed7d") else u.optInt("failed30d")).let { if (it == 0 && u.optInt("failed") > 0 && range == 30) u.optInt("failed") else it }
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.ArrowBack, "Back") }
                    Column(Modifier.weight(1f)) {
                        Text("Usage detail", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(range == 7, { range = 7 }, label = { Text("7 days") })
                        FilterChip(range == 30, { range = 30 }, label = { Text("30 days") })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.weight(1f)) {
                            Column(Modifier.padding(14.dp)) { Text("$total", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold); Text("calls", style = MaterialTheme.typography.bodySmall) }
                        }
                        Surface(shape = RoundedCornerShape(8.dp), color = if (failed > 0) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.weight(1f)) {
                            Column(Modifier.padding(14.dp)) { Text("$failed", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold); Text("failed", style = MaterialTheme.typography.bodySmall) }
                        }
                        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.weight(1f)) {
                            Column(Modifier.padding(14.dp)) {
                                Text(if (total > 0) "${((total - failed) * 100 / total)}%" else "–", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                                Text("succeeded", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    val tools = u.optJSONArray("byTool")
                    if (tools != null && tools.length() > 0) {
                        Text("Calls by tool", fontWeight = FontWeight.SemiBold)
                        val top = (0 until tools.length()).maxOf { tools.getJSONObject(it).optInt("count") }.coerceAtLeast(1)
                        for (i in 0 until tools.length()) {
                            val t = tools.getJSONObject(i)
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row {
                                    Text(t.optString("tool"), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                                    Text("${t.optInt("count")} · ${t.optDouble("percent")}%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                LinearProgressIndicator(progress = { t.optInt("count").toFloat() / top }, modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)))
                            }
                        }
                    }
                    if (u.optInt("last24h") > 0 || u.optInt("last7d") > 0) Text("Last 24 hours: ${u.optInt("last24h")} · last 7 days: ${u.optInt("last7d")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val wk = u.optJSONArray("weekly")
                    if (wk != null && wk.length() > 0) {
                        Text("Each week", fontWeight = FontWeight.SemiBold)
                        val weeks = (0 until wk.length()).map { wk.getJSONObject(it) }
                        val wpeak = (weeks.maxOfOrNull { it.optInt("total") } ?: 1).coerceAtLeast(1)
                        Row(Modifier.fillMaxWidth().height(96.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                            weeks.forEach { w ->
                                val t = w.optInt("total"); val f = w.optInt("failed")
                                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("$t", style = MaterialTheme.typography.labelSmall)
                                    Box(Modifier.fillMaxWidth().height((60f * t / wpeak).coerceAtLeast(3f).dp).clip(RoundedCornerShape(6.dp)).background(if (f > 0) MaterialTheme.colorScheme.error.copy(alpha = 0.7f) else MaterialTheme.colorScheme.primary))
                                    Text(w.optString("start").drop(5), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    Text("Each day", fontWeight = FontWeight.SemiBold)
                    days.reversed().forEach { d ->
                        val t = d.optInt("total"); val f = d.optInt("failed")
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row {
                                Text(d.optString("day").drop(5), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                Text(if (f > 0) "$t calls · $f failed" else "$t calls", style = MaterialTheme.typography.bodySmall, color = if (f > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                                Row(Modifier.fillMaxHeight()) {
                                    if (t - f > 0) Box(Modifier.fillMaxHeight().weight((t - f).toFloat() / peak).background(MaterialTheme.colorScheme.primary))
                                    if (f > 0) Box(Modifier.fillMaxHeight().weight(f.toFloat() / peak).background(MaterialTheme.colorScheme.error))
                                    if (peak - t > 0) Spacer(Modifier.weight((peak - t).toFloat() / peak))
                                }
                            }
                        }
                    }
                    val recent = u.optJSONArray("recent")
                    if (recent != null && recent.length() > 0) {
                        Text("All calls", fontWeight = FontWeight.SemiBold)
                        for (i in 0 until recent.length()) {
                            val o = recent.getJSONObject(i)
                            val ok = o.optBoolean("ok", true)
                            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.Cancel, null, tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(o.optString("tool"), fontFamily = FontFamily.Monospace, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(o.optString("at").take(19).replace('T', ' '), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text(if (ok) "Done" else "Failed", style = MaterialTheme.typography.labelMedium, color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                    val rf = u.optJSONArray("recentFailed") ?: JSONArray()
                    if (rf.length() > 0) {
                        Text("Recent failures", fontWeight = FontWeight.SemiBold)
                        for (i in 0 until rf.length()) {
                            val o = rf.getJSONObject(i)
                            Row {
                                Text(o.optString("tool"), Modifier.weight(1f), fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                                Text(o.optString("at").take(16).replace('T', ' '), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

// ───────────────────────── Plans ─────────────────────────

private data class PlanInfo(val rank: Int, val key: String, val name: String, val price: String, val lines: List<String>, val tagline: String = "", val billing: String = "")

private val PLANS_BUILTIN = listOf(
    PlanInfo(0, "free", "Free", "$0", listOf("3 rooms, 30 devices per room", "1 GB for your account, shared by all rooms, files up to 500 MB", "Browse devices, terminal (CMD), clipboard", "1 basic view-only AI connector · 100 calls/day")),
    PlanInfo(1, "pro", "Pro", "$8/mo", listOf("Everything in Free, plus", "30 rooms, 100 devices per room", "Up to 500 GB for your account, shared by all rooms, files up to 5 GB", "Copy and send files, power and alerts, admin terminal", "App icons and End task, screen preview, audio, 7-day audit trail", "Up to 1,000 connectors with full control · 10,000 calls/day")),
    PlanInfo(2, "extended", "Extended", "$25/mo", listOf("Everything in Pro, plus", "Unlimited rooms and devices", "Up to 1 TB for your account, shared by all rooms, files up to 5 GB", "Delete and rename, scheduled power, mouse and keyboard control", "Browser profiles and tab names, screen recording, shell choice", "Full audit history and export · unlimited connectors and calls")),
)

/** Plans come from the app_content table (key "plans") so the text can be edited online; the built-in list is the fallback. */
private fun parsePlans(j: JSONObject?): Triple<String, String, List<PlanInfo>>? {
    val arr = j?.optJSONArray("plans") ?: return null
    val list = (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        val ls = o.optJSONArray("lines")
        PlanInfo(o.optInt("rank", i), o.optString("key"), o.optString("name"), o.optString("price"),
            if (ls == null) emptyList() else (0 until ls.length()).map { ls.optString(it) },
            o.optString("tagline"), o.optString("billing"))
    }.sortedBy { it.rank }
    if (list.isEmpty()) return null
    return Triple(j.optString("title", "Get more FileLink"), j.optString("subtitle", "More rooms, devices, storage and control"), list)
}

/** Two letters, for example ET; null without a SIM card. Needs no permission. */
private fun simCountry(ctx: android.content.Context): String? = runCatching {
    val t = ctx.getSystemService(android.content.Context.TELEPHONY_SERVICE) as? android.telephony.TelephonyManager
    listOf(t?.simCountryIso, t?.networkCountryIso).firstOrNull { it?.length == 2 }?.uppercase()
}.getOrNull()

/** Plan to its price a month, and under it what is really paid when that is another money. */
private fun localPrices(j: JSONObject): Map<String, Pair<String, String>> {
    fun write(n: Double, cur: String) = if (cur == "USD") "$" + (if (n % 1.0 == 0.0) n.toLong().toString() else "%.2f".format(n)) else cur + " " + java.text.NumberFormat.getInstance().apply { maximumFractionDigits = if (n >= 100 || n % 1.0 == 0.0) 0 else 2 }.format(n)
    val cur = j.optString("currency"); val prices = j.optJSONObject("prices") ?: return emptyMap()
    val local = j.optJSONObject("local")
    return listOf("pro", "extended").filter { prices.has(it) }.associateWith { k ->
        val real = write(prices.optDouble(k), cur) + "/mo"
        val here = local?.optJSONObject("prices")?.takeIf { it.has(k) }?.let { write(it.optDouble(k), local.optString("currency")) + "/mo" }
        if (here == null) real to "" else here to "By today's rate. The price is $real."
    }
}

@Composable
fun PlansPage(user: User, onUser: (User) -> Unit) {
    val ctx = LocalContext.current
    var remote by remember { mutableStateOf(parsePlans(Api.store?.cacheGet("plansContent")?.let { runCatching { JSONObject(it) }.getOrNull() })) }
    var loadingPlans by remember { mutableStateOf(remote == null) }
    LaunchedEffect(Unit) {
        try {
            val c = Api.call("appContent").optJSONObject("content")?.optJSONObject("plans")
            parsePlans(c)?.let { remote = it; Api.store?.cachePut("plansContent", c.toString()) }
        } catch (_: Exception) { }
        loadingPlans = false
    }
    val heading = remote?.first ?: "Get more FileLink"
    val subheading = remote?.second ?: "More rooms, devices, storage and control"
    val PLANS = remote?.third ?: PLANS_BUILTIN
    val scope = rememberCoroutineScope()
    val cur = tierRank(user.tierLabel)
    // The prices in the money of the person's country: of the SIM card, or where the server sees the phone.
    val land = remember { simCountry(ctx) }
    var money by remember { mutableStateOf<Map<String, Pair<String, String>>>(emptyMap()) }
    LaunchedEffect(Unit) { runCatching { Api.call("payments", buildMap { land?.let { put("country", it) } }, user = user) }.getOrNull()?.let { money = localPrices(it) } }
    var busy by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var bad by remember { mutableStateOf(false) }
    var welcome by remember { mutableStateOf<PlanInfo?>(null) }
    var paying by remember { mutableStateOf<PlanInfo?>(null) }
    fun opened(p: PlanInfo) { onUser(user.copy(tierLabel = p.name)); note = null; bad = false; paying = null; welcome = p }
    // The payment happens in the browser: look now and then whether it has arrived.
    LaunchedEffect(paying) {
        val p = paying ?: return@LaunchedEffect
        repeat(150) {
            kotlinx.coroutines.delay(4000)
            val label = runCatching { Api.call("userMe", user = user).optString("tierLabel") }.getOrNull() ?: ""
            if (tierRank(label) >= p.rank) { opened(p); return@LaunchedEffect }
        }
        paying = null
    }
    welcome?.let { PlanWelcome(it.name, it.lines) { welcome = null } }

    fun buy(p: PlanInfo) {
        scope.launch {
            busy = p.key; note = null
            try {
                // A server without online payment gives the plan directly; one with it refuses that and wants the checkout.
                val direct = runCatching { Api.call("setTier", mapOf("tier" to p.key, "months" to 1), user = user) }.isSuccess
                val j = if (direct) null else Api.call("startCheckout", buildMap { put("tier", p.key); land?.let { put("country", it) } }, user = user)
                if (j == null || j.optBoolean("upgraded")) opened(p)
                else {
                    val url = j.optString("url")
                    if (url.isNotBlank()) { open(ctx, url); paying = p } else { note = "Checkout is not available right now"; bad = true }
                }
            } catch (e: Exception) { note = errText(e); bad = true }
            busy = null
        }
    }

    val tagline = mapOf("free" to "To get started", "pro" to "For everyday work", "extended" to "For full control")
    if (loadingPlans) LinearProgressIndicator(Modifier.fillMaxWidth())
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(heading, Modifier.fillMaxWidth(), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Medium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(subheading, Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        PLANS.forEach { p ->
            val mine = p.rank == cur
            val lower = p.rank < cur
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = androidx.compose.foundation.BorderStroke(if (mine) 1.5.dp else 1.dp, if (mine) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().alpha(if (lower) 0.5f else 1f),
            ) {
                Column {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(p.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Medium)
                        Text(p.tagline.ifBlank { tagline[p.key] ?: "" }, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(10.dp))
                        Text(money[p.key]?.first ?: p.price, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                        money[p.key]?.second?.takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        Text(p.billing.ifBlank { if (p.rank == 0) "Free forever" else "Billed monthly" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(10.dp))
                        when {
                            mine -> Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(8.dp)) { Text(if (p.rank == 0) "Get started" else if (p.key == "pro") "Subscribe" else "Subscribe to Extended") }
                            lower -> Button(onClick = {}, enabled = false, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(8.dp)) { Text(if (p.rank == 0) "Get started" else "Subscribe") }
                            BuildConfig.PLAY -> {}
                            else -> Button(onClick = { buy(p) }, enabled = busy == null, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(8.dp)) {
                                if (busy == p.key) ClaudeSpinner(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary) else Text(if (p.key == "pro") "Subscribe" else "Subscribe to Extended", fontWeight = FontWeight.SemiBold)
                            }
                        }
                        if (mine || lower) Text(if (mine) "This is your plan now." else "You have a higher plan, which has all of this.", Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (p.rank > 0 && !mine && !lower && !BuildConfig.PLAY) Text("You pay on the secure page of the payment company. FileLink never sees your card.", Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (p.rank > 0) Text("Everything in ${PLANS.getOrNull(p.rank - 1)?.name ?: "the previous plan"}, plus:", fontWeight = FontWeight.Medium)
                        p.lines.forEach { line ->
                            Row(verticalAlignment = Alignment.Top) {
                                Icon(Icons.Filled.Check, null, Modifier.size(20.dp).padding(top = 2.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(12.dp))
                                Text(line, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
        }
        note?.let { Text(it, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
    }
}
