package com.filelink.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun ProfilePage(user: User, onUser: (User) -> Unit, onLogout: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    var nickname by remember { mutableStateOf(user.nickname ?: "") }
    var username by remember { mutableStateOf(user.username) }
    var password by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var bad by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    fun report(m: String, isErr: Boolean) { note = m; bad = isErr }

    val ctx = androidx.compose.ui.platform.LocalContext.current
    var working by remember { mutableStateOf<String?>(null) }
    var deleteOpen by remember { mutableStateOf(false) }
    var delPass by remember { mutableStateOf("") }
    var exported by remember { mutableStateOf<String?>(null) }
    val saver = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val data = exported
        if (uri != null && data != null) runCatching { ctx.contentResolver.openOutputStream(uri)?.use { it.write(data.toByteArray()) } }.onSuccess { note = "Your data was saved"; bad = false }.onFailure { note = "Could not save the file"; bad = true }
        exported = null
    }
    working?.let { BusyDialog(it) { working = null } }

    if (deleteOpen) AlertDialog(
        onDismissRequest = { deleteOpen = false },
        title = { Text("Delete your account?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("This permanently deletes your account and the rooms you own. It cannot be undone. Enter your password to confirm.")
                OutlinedTextField(delPass, { delPass = it }, singleLine = true, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation())
            }
        },
        confirmButton = {
            TextButton(enabled = delPass.isNotEmpty(), onClick = {
                deleteOpen = false
                scope.launch {
                    working = "Deleting account…"
                    try { Api.call("deleteAccount", mapOf("password" to delPass), user = user); working = null; onLogout() }
                    catch (e: Exception) { working = null; report(errText(e), true) }
                }
            }) { Text("Delete forever", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { deleteOpen = false }) { Text("Cancel") } },
    )
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ProfilePicture(user, onUser)
        Text("Display name", fontWeight = FontWeight.SemiBold)
        OutlinedTextField(nickname, { nickname = it.take(24) }, singleLine = true, label = { Text("Nickname") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp))
        Button(
            enabled = !busy && nickname.trim().length >= 2 && nickname.trim() != (user.nickname ?: ""),
            modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(8.dp),
            onClick = {
                scope.launch {
                    busy = true
                    try {
                        val j = Api.call("setNickname", mapOf("nickname" to nickname.trim()), user = user)
                        val n = j.optString("nickname", nickname.trim())
                        onUser(user.copy(nickname = n)); report("Nickname saved", false)
                    } catch (e: Exception) { report(errText(e), true) }
                    busy = false
                }
            },
        ) { Text("Save nickname") }

        Spacer(Modifier.height(8.dp))
        Text("Username (used to sign in)", fontWeight = FontWeight.SemiBold)
        OutlinedTextField(username, { username = it.trim().lowercase().take(32) }, singleLine = true, label = { Text("Username") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp))
        OutlinedTextField(
            password, { password = it }, singleLine = true, label = { Text("Current password") }, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(8.dp),
        )
        Text("3 to 32 letters, numbers, dot, dash or underscore.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(
            enabled = !busy && username.length >= 3 && username != user.username && password.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(8.dp),
            onClick = {
                scope.launch {
                    busy = true
                    try {
                        val j = Api.call("changeUsername", mapOf("username" to username, "password" to password), user = user)
                        val n = j.optString("username", username)
                        onUser(user.copy(username = n)); password = ""; report("Username changed to $n", false)
                    } catch (e: Exception) { report(errText(e), true) }
                    busy = false
                }
            },
        ) { Text("Change username") }
        if (busy) LoadingRow()
        note?.let { Text(it, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
        Text("Plan: ${user.tierLabel.ifBlank { "Free" }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider()
        Text("Your account", fontWeight = FontWeight.SemiBold)
        OutlinedButton(modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(8.dp), onClick = {
            scope.launch {
                working = "Collecting your data…"
                try {
                    val j = Api.call("exportAccountData", user = user)
                    exported = j.toString(2); saver.launch("filelink-data.json")
                } catch (e: Exception) { report(errText(e), true) }
                working = null
            }
        }) { Icon(Icons.Filled.Download, null); Spacer(Modifier.width(8.dp)); Text("Download my data") }
        OutlinedButton(modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(8.dp), onClick = {
            scope.launch {
                working = "Opening billing…"
                try {
                    val u = Api.call("openBillingPortal", user = user).optString("url")
                    if (u.isNotBlank()) open(ctx, u) else report("No subscription to manage", true)
                } catch (e: Exception) { report(errText(e), true) }
                working = null
            }
        }) { Icon(Icons.Filled.CreditCard, null); Spacer(Modifier.width(8.dp)); Text("Manage subscription") }
        OutlinedButton(modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(8.dp), onClick = { delPass = ""; deleteOpen = true },
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Icon(Icons.Filled.DeleteForever, null); Spacer(Modifier.width(8.dp)); Text("Delete my account") }
    }
}

private data class OwnedRoom(val code: String, val name: String, val visibility: String, val approval: Boolean, val devices: Int)

@Composable
fun RoomsManagePage(user: User, rooms: List<RoomRow>, onChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    var owned by remember { mutableStateOf<List<OwnedRoom>?>(null) }
    var edit by remember { mutableStateOf<OwnedRoom?>(null) }
    var text by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var bad by remember { mutableStateOf(false) }

    fun load() {
        scope.launch {
            try {
                val j = Api.call("ownerRoomSettings", user = user)
                val a = j.optJSONArray("rooms") ?: org.json.JSONArray()
                owned = (0 until a.length()).map {
                    val o = a.getJSONObject(it)
                    OwnedRoom(o.optString("code"), o.optString("name"), o.optString("visibility", "private"), o.optBoolean("joinApproval", true), o.optInt("devices"))
                }
            } catch (e: Exception) { note = errText(e); bad = true; owned = emptyList() }
        }
    }
    LaunchedEffect(Unit) { load() }

    var working by remember { mutableStateOf<String?>(null) }
    working?.let { BusyDialog(it) { working = null } }
    fun save(code: String, fields: Map<String, Any?>, done: String) {
        scope.launch {
            working = when { fields.containsKey("joinApproval") -> if (fields["joinApproval"] == true) "Turning approval on…" else "Turning approval off…"; fields.containsKey("visibility") -> "Changing visibility…"; fields.containsKey("name") -> "Renaming room…"; else -> "Saving…" }
            try { Api.call("ownerSetRoomAccess", mapOf<String, Any?>("code" to code) + fields, user = user); note = done; bad = false; load(); onChanged() }
            catch (e: Exception) { note = errText(e); bad = true }
            working = null
        }
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Rename a room and choose who can find and join it. Only the owner can change these.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        note?.let { Text(it, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
        if (owned == null) LoadingRow()
        if (owned?.isEmpty() == true) Text("You do not own a room yet.")
        owned?.forEach { r ->
            Group {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.MeetingRoom, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(r.name, fontWeight = FontWeight.SemiBold)
                            Text("Code ${r.code} · ${r.devices} device${if (r.devices == 1) "" else "s"}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { text = r.name; edit = r }) { Icon(Icons.Filled.Edit, "Rename room") }
                    }
                    Text("Visibility", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(r.visibility == "private", { if (r.visibility != "private") save(r.code, mapOf("visibility" to "private"), "${r.name} is now private") }, label = { Text("Private") }, leadingIcon = { Icon(Icons.Filled.Lock, null, Modifier.size(18.dp)) })
                        FilterChip(r.visibility == "public", { if (r.visibility != "public") save(r.code, mapOf("visibility" to "public"), "${r.name} is now public") }, label = { Text("Public") }, leadingIcon = { Icon(Icons.Filled.Public, null, Modifier.size(18.dp)) })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Approve new devices", fontWeight = FontWeight.Medium)
                            Text("Anyone joining waits until you approve them.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = r.approval, onCheckedChange = { v -> save(r.code, mapOf("joinApproval" to v), if (v) "Approval is on" else "Approval is off") })
                    }
                }
            }
        }
    }
    edit?.let { r ->
        AlertDialog(
            onDismissRequest = { edit = null },
            title = { Text("Rename room") },
            text = { OutlinedTextField(text, { text = it.take(80) }, singleLine = true, label = { Text("Room name") }, shape = RoundedCornerShape(8.dp)) },
            confirmButton = {
                TextButton(enabled = text.trim().isNotEmpty(), onClick = { edit = null; save(r.code, mapOf("name" to text.trim()), "Room renamed") }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { edit = null }) { Text("Cancel") } },
        )
    }
}
