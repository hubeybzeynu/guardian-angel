package com.filelink.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject

/**
 * "Accept" and "Remove" on a device: kept on the phone first, then sent to the database. The answer is there at once,
 * it is not lost without a network, and the same question never comes back.
 */
data class DeviceJob(val id: String, val op: String, val name: String)

object DeviceJobs {
    private fun key(room: String) = "deviceJobs:$room"

    fun read(store: Store, room: String): List<DeviceJob> = runCatching {
        val a = JSONArray(store.getString(key(room)) ?: "[]")
        (0 until a.length()).map { a.getJSONObject(it).let { j -> DeviceJob(j.getString("id"), j.getString("op"), j.getString("name")) } }
    }.getOrDefault(emptyList())

    private fun write(store: Store, room: String, jobs: List<DeviceJob>) {
        val a = JSONArray()
        jobs.takeLast(200).forEach { a.put(JSONObject().put("id", it.id).put("op", it.op).put("name", it.name)) }
        store.putString(key(room), a.toString())
    }

    /** The newest answer about a device replaces the older one. */
    fun add(store: Store, room: String, job: DeviceJob) = write(store, room, read(store, room).filter { it.id != job.id } + job)
    fun drop(store: Store, room: String, job: DeviceJob) = write(store, room, read(store, room).filter { it != job })

    /** What the person already answered is shown at once, also before the database knows it. */
    fun apply(devices: List<DeviceRow>, jobs: List<DeviceJob>): List<DeviceRow> {
        if (jobs.isEmpty()) return devices
        val by = jobs.associateBy { it.id }
        return devices.filter { by[it.id]?.op != "remove" }.map { d -> by[d.id]?.let { d.copy(name = it.name.ifBlank { d.name }, accepted = true) } ?: d }
    }

    /** No answer from the server, or it is too busy: later again. Everything else is a real "no". */
    fun isTemporary(e: Exception) = e !is ApiException || e.status == 0 || e.status == 408 || e.status == 429 || e.status >= 500

    data class Sent(val done: List<DeviceJob>, val devices: List<DeviceRow>?, val problem: String?)

    suspend fun send(store: Store, session: RoomSession): Sent {
        val done = mutableListOf<DeviceJob>(); var devices: List<DeviceRow>? = null; var problem: String? = null
        for (j in read(store, session.code)) {
            try {
                val r = if (j.op == "remove") Api.deleteDevice(session, j.id) else Api.renameDevice(session, j.id, j.name)
                devices = Api.devicesFrom(r); drop(store, session.code, j); done += j
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isTemporary(e)) break
                drop(store, session.code, j)
                // Not there any more: that is what was asked for.
                if ((e as ApiException).status == 404) done += j else problem = e.message
            }
        }
        return Sent(done, devices, problem)
    }
}

/** "Are you sure?" The name has to be typed, so nobody removes a device by accident. */
@Composable
fun RemoveDeviceDialog(d: DeviceRow, onCancel: () -> Unit, onRemove: () -> Unit) {
    var typed by remember(d.id) { mutableStateOf("") }
    val same = typed.trim().replace(Regex("\\s+"), " ").equals(d.name.trim().replace(Regex("\\s+"), " "), ignoreCase = true)
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Are you sure?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("This removes ${d.name} from the room, with everything that still waits for it.")
                OutlinedTextField(typed, { typed = it }, singleLine = true, label = { Text("Type the name of the device") }, placeholder = { Text(d.name) }, shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(enabled = same, onClick = onRemove) { Text("Delete", color = if (same) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** A device that signed in for the first time: it is yours, or it goes. Asked once. */
@Composable
fun NewDeviceCard(d: DeviceRow, onAccept: () -> Unit, onRemove: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text("New device signed in", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(listOf(d.name, d.platform).filter { it.isNotBlank() }.joinToString(", "), color = MaterialTheme.colorScheme.onPrimaryContainer)
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onAccept, shape = RoundedCornerShape(10.dp)) { Text("Accept") }
                OutlinedButton(onClick = onRemove, shape = RoundedCornerShape(10.dp)) { Text("Remove") }
            }
        }
    }
}
