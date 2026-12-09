package com.filelink.app

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Round brand icon: the provider's colour with its letter. */
@Composable
fun ProviderBadge(letter: String, color: String, size: Dp = 38.dp) {
    val c = runCatching { Color(android.graphics.Color.parseColor(color)) }.getOrDefault(Color.Gray)
    Box(Modifier.size(size).clip(CircleShape).background(c), contentAlignment = Alignment.Center) {
        Text(letter, color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.45f).sp)
    }
}

private fun statusText(s: String) = when (s) {
    "ok" -> "Working"; "out_of_credit" -> "Out of credit, using the next one"; "bad_key" -> "Key rejected"
    "bad_model" -> "Model not found"; "error" -> "Error"; else -> "Not used yet"
}

private fun JSONArray.list(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

/** Connect AI providers with your own keys; the AI uses them in order and moves on when one runs out of credit. */
@Composable
fun AiProvidersPage(user: User) {
    val scope = rememberCoroutineScope()
    var providers by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var catalog by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    val notes = remember { mutableStateMapOf<String, String>() }
    var adding by remember { mutableStateOf(false) }
    var removeFor by remember { mutableStateOf<JSONObject?>(null) }

    fun load() {
        scope.launch {
            try {
                val j = Api.call("aiProviders", user = user)
                providers = j.getJSONArray("providers").list()
                catalog = j.getJSONArray("catalog").list()
                err = null
            } catch (e: Exception) { err = errText(e) }
            loaded = true
        }
    }
    LaunchedEffect(Unit) { load() }
    fun info(id: String) = catalog.firstOrNull { it.optString("id") == id }

    fun run(key: String, block: suspend () -> Unit) {
        scope.launch {
            busy = key; err = null
            try { block(); load() } catch (e: Exception) { err = errText(e) }
            busy = null
        }
    }

    removeFor?.let { p ->
        AlertDialog(
            onDismissRequest = { removeFor = null },
            title = { Text("Remove ${p.optString("name")}?") },
            text = { Text("Its key is deleted from FileLink. The AI will use the next provider.") },
            confirmButton = { TextButton(onClick = { removeFor = null; run("rm", { Api.call("aiProviderRemove", mapOf("id" to p.optString("id")), user = user) }) }) { Text("Remove", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { removeFor = null }) { Text("Cancel") } },
        )
    }

    if (!loaded) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ClaudeSpinner() }; return }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            "Connect your own AI accounts. FileLink AI uses them from top to bottom and switches to the next one when a provider runs out of credit. Keys are stored encrypted and never shown again.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (providers.isEmpty()) Text("No providers yet. Add your first one.", style = MaterialTheme.typography.bodyMedium)
        providers.forEachIndexed { i, p ->
            val id = p.optString("id")
            val inf = info(p.optString("provider"))
            val enabled = p.optBoolean("enabled", true)
            Group {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("${i + 1}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                        ProviderBadge(inf?.optString("letter") ?: "+", inf?.optString("color") ?: "#6B7280")
                        Column(Modifier.weight(1f)) {
                            Text("${p.optString("name")}  …${p.optString("keyHint")}", fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text(
                                "${p.optString("effectiveModel")} · " + if (enabled) statusText(p.optString("status")) else "Off",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                            )
                        }
                        IconButton(enabled = busy == null, onClick = { removeFor = p }) { Icon(Icons.Filled.Delete, "Delete this key", tint = MaterialTheme.colorScheme.error) }
                    }
                    val note = notes[id] ?: p.optString("error").takeIf { it.isNotBlank() && p.optString("status") != "ok" }
                    if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(enabled = busy == null, onClick = {
                            run("test:$id") {
                                notes[id] = "Testing…"
                                notes[id] = try {
                                    val t = Api.call("aiProviderTest", mapOf("id" to id), user = user)
                                    if (t.optBoolean("ok")) "Works (${t.optInt("ms")} ms)" else "Failed: ${t.optString("error")}"
                                } catch (e: Exception) { "Failed: ${errText(e)}" }
                            }
                        }) { if (busy == "test:$id") CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp) else Text("Test") }
                        OutlinedButton(enabled = busy == null, onClick = { run("en:$id") { Api.call("aiProviderUpdate", mapOf("id" to id, "enabled" to !enabled), user = user) } }) { Text(if (enabled) "Turn off" else "Turn on") }
                        IconButton(enabled = busy == null && i > 0, onClick = {
                            val ids = providers.map { it.optString("id") }.toMutableList(); ids.add(i - 1, ids.removeAt(i))
                            run("order") { Api.call("aiProvidersReorder", mapOf("order" to ids), user = user) }
                        }) { Icon(Icons.Filled.ArrowUpward, "Move up") }
                        IconButton(enabled = busy == null && i < providers.size - 1, onClick = {
                            val ids = providers.map { it.optString("id") }.toMutableList(); ids.add(i + 1, ids.removeAt(i))
                            run("order") { Api.call("aiProvidersReorder", mapOf("order" to ids), user = user) }
                        }) { Icon(Icons.Filled.ArrowDownward, "Move down") }
                    }
                }
            }
        }

        Button(onClick = { adding = true }, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(25.dp)) {
            Icon(Icons.Filled.Add, null); Spacer(Modifier.width(8.dp)); Text("Add a provider")
        }
        if (adding) AddProviderSheet(catalog, busy, onClose = { adding = false }) { guess, key, model, base ->
            run("add") {
                val r = Api.call("aiProviderAdd", mapOf("provider" to guess, "apiKey" to key, "model" to model, "baseUrl" to base, "label" to ""), user = user)
                val id = r.getJSONObject("provider").optString("id")
                adding = false
                notes[id] = try {
                    val t = Api.call("aiProviderTest", mapOf("id" to id), user = user)
                    if (t.optBoolean("ok")) "Works (${t.optInt("ms")} ms)" else "Saved, but the test failed: ${t.optString("error")}"
                } catch (e: Exception) { "Saved, but the test failed: ${errText(e)}" }
            }
        }
        err?.let { Text(if (it.contains("Unknown action")) "The server has not been updated with AI providers yet. Publish the latest version of the site (Lovable: Publish, then Update) and try again." else it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun AddProviderSheet(catalog: List<JSONObject>, busy: String?, onClose: () -> Unit, onSave: (String, String, String, String) -> Unit) {
    var chosen by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    var base by remember { mutableStateOf("") }
    fun detect(k: String): String {
        var best = ""; var len = 0
        for (c in catalog) {
            val pre = c.optJSONArray("prefixes") ?: continue
            for (j in 0 until pre.length()) { val s = pre.getString(j); if (s.length > len && k.startsWith(s)) { best = c.optString("id"); len = s.length } }
        }
        return best
    }
    val guess = chosen.ifBlank { detect(key.trim()) }
    val gi = catalog.firstOrNull { it.optString("id") == guess }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Add API key", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                catalog.forEach { c ->
                    FilterChip(
                        selected = guess == c.optString("id"), onClick = { chosen = c.optString("id") },
                        label = { Text(c.optString("name")) },
                        leadingIcon = { ProviderBadge(c.optString("letter"), c.optString("color"), 20.dp) },
                    )
                }
            }
            OutlinedTextField(
                key, { key = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("API key") },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            if (gi != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ProviderBadge(gi.optString("letter"), gi.optString("color"), 22.dp)
                Text(if (chosen.isBlank()) "Looks like ${gi.optString("name")}" else gi.optString("name"), style = MaterialTheme.typography.bodySmall)
            }
            if (guess == "custom") OutlinedTextField(base, { base = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Base URL (https://…/v1)") })
            OutlinedTextField(
                model, { model = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Model (optional)") },
                placeholder = { Text(gi?.optString("defaultModel").orEmpty()) },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = busy == null && key.trim().length >= 12 && guess.isNotBlank(),
                    onClick = { onSave(guess, key.trim(), model.trim(), base.trim()) },
                ) { if (busy == "add") CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White) else Text("Save and test") }
                TextButton(onClick = onClose) { Text("Cancel") }
            }
        }
    }
}
