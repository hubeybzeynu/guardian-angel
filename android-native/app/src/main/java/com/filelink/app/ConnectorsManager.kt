package com.filelink.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.animateContentSize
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
    var create by remember { mutableStateOf(false) }
    var shown by remember { mutableStateOf<Pair<String, String>?>(null) } // name to url (shown once)
    var usageFor by remember { mutableStateOf<JSONObject?>(null) }
    var usage by remember { mutableStateOf<JSONObject?>(null) }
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
        if (data == null && err == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (data?.optBoolean("needsMigration") == true) {
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.errorContainer) {
                Text("Connectors are not set up on this server yet. The site owner has to finish a database update.", Modifier.padding(14.dp), color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }

        if (plan != null) {
            Group {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Your connector allowance", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.primaryContainer) {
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

        Button(onClick = { create = true }, enabled = data != null && data?.optBoolean("needsMigration") != true && activeCount < maxCount, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(26.dp)) {
            Icon(Icons.Filled.Add, null); Spacer(Modifier.width(8.dp)); Text("Generate a new connector")
        }
        if (data != null && activeCount >= maxCount) Text("You reached the connector limit of your plan. Revoke or delete one, or upgrade.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        for (i in 0 until links.length()) {
            val l = links.getJSONObject(i)
            val revoked = l.optBoolean("revoked"); val expired = l.optBoolean("expired")
            val state = when { revoked -> "Revoked"; expired -> "Expired"; else -> "Active" }
            var open by remember(l.optString("id")) { mutableStateOf(false) }
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth().animateContentSize()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Filled.Power, null, tint = if (state == "Active") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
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
                                scope.launch { note = try { Api.call("connectorUpdate", mapOf("id" to id, "requireApproval" to v), user = user); load(); null } catch (e: Exception) { errText(e) } }
                            })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Block deleting and power actions", Modifier.weight(1f))
                            Switch(checked = l.optBoolean("blockDestructive"), enabled = !revoked, onCheckedChange = { v ->
                                scope.launch { note = try { Api.call("connectorUpdate", mapOf("id" to id, "blockDestructive" to v), user = user); load(); null } catch (e: Exception) { errText(e) } }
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
                        Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AssistChip(onClick = {
                                usageFor = l; usage = null
                                scope.launch { usage = try { Api.call("connectorUsage", mapOf("id" to id), user = user) } catch (e: Exception) { JSONObject().put("error", errText(e)) } }
                            }, label = { Text("Usage") }, leadingIcon = { Icon(Icons.Filled.BarChart, null, Modifier.size(18.dp)) })
                            if (!revoked) AssistChip(onClick = { confirm = Triple("rotate", l, "Generate a new link? The old link stops working at once.") }, label = { Text("New link") }, leadingIcon = { Icon(Icons.Filled.Autorenew, null, Modifier.size(18.dp)) })
                            if (!revoked) AssistChip(onClick = { confirm = Triple("revoke", l, "Revoke this connector? The assistant loses access immediately.") }, label = { Text("Revoke") }, leadingIcon = { Icon(Icons.Filled.Block, null, Modifier.size(18.dp)) })
                            AssistChip(onClick = { confirm = Triple("delete", l, "Delete this connector for good?") }, label = { Text("Delete") }, leadingIcon = { Icon(Icons.Filled.Delete, null, Modifier.size(18.dp)) })
                        }
                    }
                }
            }
        }
    }

    if (create) CreateConnectorDialog(maxLevel, onDismiss = { create = false }) { name, client, level, days ->
        create = false
        scope.launch {
            try {
                val f = mutableMapOf<String, Any?>("name" to name, "client" to client, "scope" to level)
                if (days > 0) f["expiresInDays"] = days
                val j = Api.call("connectorCreate", f, user = user)
                shown = name to j.optString("url"); load()
            } catch (e: Exception) { note = errText(e) }
        }
    }

    shown?.let { (name, url) ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Copy the link for $name") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("This link is shown only once. Paste it into your AI assistant as a custom connector.")
                    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        Text(url, Modifier.padding(12.dp), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = { copy(ctx, "FileLink connector", url); note = "Link copied" }) { Icon(Icons.Filled.ContentCopy, null); Spacer(Modifier.width(8.dp)); Text("Copy link") }
                }
            },
            confirmButton = { TextButton(onClick = { shown = null }) { Text("Done") } },
        )
    }

    confirm?.let { (kind, l, msgText) ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(l.optString("name")) }, text = { Text(msgText) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    val id = l.optString("id")
                    scope.launch {
                        try {
                            when (kind) {
                                "rotate" -> { val j = Api.call("connectorRotate", mapOf("id" to id), user = user); shown = l.optString("name") to j.optString("url") }
                                "revoke" -> { Api.call("connectorRevoke", mapOf("id" to id), user = user); note = "Revoked" }
                                else -> { Api.call("connectorDelete", mapOf("id" to id), user = user); note = "Deleted" }
                            }
                            load()
                        } catch (e: Exception) { note = errText(e) }
                    }
                }) { Text("Yes") }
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
                        u == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                        u.has("error") -> Text(u.optString("error"), color = MaterialTheme.colorScheme.error)
                        u.optBoolean("needsMigration") -> Text("Usage tracking is not set up on this server yet.")
                        else -> {
                            Text("${u.optInt("total")} calls in total · ${u.optInt("failed")} failed")
                            Text("${u.optInt("last24h")} in the last 24 hours · ${u.optInt("last7d")} in 7 days")
                            Text("${u.optDouble("shareOfAll")}% of all your connector calls")
                            val bt = u.optJSONArray("byTool") ?: JSONArray()
                            if (bt.length() > 0) Text("Most used tools", fontWeight = FontWeight.SemiBold)
                            for (i in 0 until bt.length()) { val t = bt.getJSONObject(i); Text("${t.optString("tool")} · ${t.optInt("count")} (${t.optDouble("percent")}%)", style = MaterialTheme.typography.bodySmall) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { usageFor = null; usage = null }) { Text("Close") } },
        )
    }
}

@Composable
private fun CreateConnectorDialog(maxLevel: String, onDismiss: () -> Unit, onCreate: (String, String, String, Int) -> Unit) {
    var name by remember { mutableStateOf("") }
    var client by remember { mutableStateOf("claude") }
    var level by remember { mutableStateOf("read") }
    var days by remember { mutableStateOf(0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New connector") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(name, { name = it.take(60) }, singleLine = true, label = { Text("Name (optional)") }, shape = RoundedCornerShape(14.dp))
                Text("Assistant", style = MaterialTheme.typography.labelMedium)
                Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CLIENTS.forEach { (k, l) -> FilterChip(client == k, { client = k }, label = { Text(l) }) }
                }
                Text("Permission", style = MaterialTheme.typography.labelMedium)
                Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LEVELS.forEach { (k, l) -> FilterChip(level == k, { level = k }, enabled = levelRank(k) <= levelRank(maxLevel), label = { Text(l) }) }
                }
                Text("Expires", style = MaterialTheme.typography.labelMedium)
                Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "Never", 7 to "7 days", 30 to "30 days", 90 to "90 days").forEach { (d, l) -> FilterChip(days == d, { days = d }, label = { Text(l) }) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onCreate(name.trim().ifBlank { CLIENTS.first { it.first == client }.second }, client, level, days) }) { Text("Generate") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ───────────────────────── Plans ─────────────────────────

private data class PlanInfo(val key: String, val name: String, val price: String, val lines: List<String>)

private val PLANS = listOf(
    PlanInfo("free", "Free", "$0", listOf("3 rooms, 30 devices per room", "1 GB per room, files up to 500 MB", "Browse devices, terminal (CMD), clipboard", "1 basic view-only AI connector · 100 calls/day")),
    PlanInfo("pro", "Pro", "$8/mo", listOf("30 rooms, 100 devices per room", "50 GB per room, files up to 5 GB", "Copy and send files, power and alerts, admin terminal", "Screen preview, audio, 7-day audit trail", "Up to 1,000 connectors with full control · 10,000 calls/day")),
    PlanInfo("extended", "Extended", "$25/mo", listOf("Unlimited rooms and devices", "500 GB per room, files up to 5 GB", "Delete and rename, scheduled power, mouse and keyboard control", "Screen recording, shell choice, full audit history and export", "Unlimited connectors and calls")),
)

@Composable
fun PlansPage(user: User) {
    val ctx = LocalContext.current
    val cur = user.tierLabel.lowercase().let { t -> PLANS.firstOrNull { t.contains(it.key) || t.contains(it.name.lowercase()) }?.key ?: "free" }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Your plan applies in the app automatically. Plans are bought and changed on the FileLink website.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        PLANS.forEach { p ->
            val mine = p.key == cur
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(p.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(p.price, fontWeight = FontWeight.SemiBold)
                    }
                    if (mine) Text("Your current plan", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    p.lines.forEach { Row { Icon(Icons.Filled.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(8.dp)); Text(it, style = MaterialTheme.typography.bodyMedium) } }
                }
            }
        }
        Button(onClick = { open(ctx, Api.sites.first()) }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(25.dp)) { Text("Manage plan on the website") }
    }
}
