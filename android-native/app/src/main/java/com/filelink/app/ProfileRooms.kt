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
fun ProfilePage(user: User, onUser: (User) -> Unit) {
    val scope = rememberCoroutineScope()
    var nickname by remember { mutableStateOf(user.nickname ?: "") }
    var username by remember { mutableStateOf(user.username) }
    var password by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var bad by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    fun report(m: String, isErr: Boolean) { note = m; bad = isErr }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Display name", fontWeight = FontWeight.SemiBold)
        OutlinedTextField(nickname, { nickname = it.take(24) }, singleLine = true, label = { Text("Nickname") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
        Button(
            enabled = !busy && nickname.trim().length >= 2 && nickname.trim() != (user.nickname ?: ""),
            modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(24.dp),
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
        OutlinedTextField(username, { username = it.trim().lowercase().take(32) }, singleLine = true, label = { Text("Username") }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp))
        OutlinedTextField(
            password, { password = it }, singleLine = true, label = { Text("Current password") }, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = RoundedCornerShape(16.dp),
        )
        Text("3 to 32 letters, numbers, dot, dash or underscore.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(
            enabled = !busy && username.length >= 3 && username != user.username && password.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().height(48.dp), shape = RoundedCornerShape(24.dp),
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
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        note?.let { Text(it, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
        Text("Plan: ${user.tierLabel.ifBlank { "Free" }}. Passwords and recovery details are managed on the FileLink website.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun RoomsManagePage(user: User, rooms: List<RoomRow>, onChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    var names by remember(rooms) { mutableStateOf(rooms.associate { it.code to it.name }) }
    var edit by remember { mutableStateOf<RoomRow?>(null) }
    var text by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var bad by remember { mutableStateOf(false) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Tap the pencil to rename a room. Only the room's owner can rename it.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        note?.let { Text(it, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
        if (rooms.isEmpty()) Text("No rooms yet.")
        rooms.forEach { r ->
            Group {
                ListItem(
                    headlineContent = { Text(names[r.code] ?: r.name, fontWeight = FontWeight.SemiBold) },
                    supportingContent = { Text("Code ${r.code} · ${r.online} of ${r.devices} devices online") },
                    leadingContent = { Icon(Icons.Filled.MeetingRoom, null, tint = MaterialTheme.colorScheme.primary) },
                    trailingContent = { IconButton(onClick = { text = names[r.code] ?: r.name; edit = r }) { Icon(Icons.Filled.Edit, "Rename room") } },
                    colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                )
            }
        }
    }
    edit?.let { r ->
        AlertDialog(
            onDismissRequest = { edit = null },
            title = { Text("Rename room") },
            text = { OutlinedTextField(text, { text = it.take(80) }, singleLine = true, label = { Text("Room name") }, shape = RoundedCornerShape(14.dp)) },
            confirmButton = {
                TextButton(enabled = text.trim().isNotEmpty(), onClick = {
                    edit = null
                    scope.launch {
                        try {
                            Api.call("ownerSetRoomAccess", mapOf("code" to r.code, "name" to text.trim()), user = user)
                            names = names + (r.code to text.trim()); note = "Room renamed"; bad = false; onChanged()
                        } catch (e: Exception) { note = errText(e); bad = true }
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { edit = null }) { Text("Cancel") } },
        )
    }
}
