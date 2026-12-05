package com.filelink.app

import android.app.DownloadManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.UUID

class TransferJob(val name: String, val kind: String /* send | receive */, val dest: String) {
    val id: String = UUID.randomUUID().toString()
    var progress by mutableStateOf(0f)      // -1 = unknown (indeterminate)
    var status by mutableStateOf("queued")  // queued | active | done | failed
    var note by mutableStateOf("")
    val at = System.currentTimeMillis()
    val live get() = status == "queued" || status == "active"
}

/** App-wide list of transfers; keeps running while the person moves between screens. */
object Transfers {
    val jobs = mutableStateListOf<TransferJob>()
    var minimized by mutableStateOf(false)
    var hidden by mutableStateOf(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val gate = Semaphore(2)

    fun start(name: String, kind: String, dest: String, block: suspend (TransferJob) -> Unit, onDone: (Boolean) -> Unit = {}): TransferJob {
        val j = TransferJob(name, kind, dest)
        jobs.add(j); hidden = false
        scope.launch {
            gate.withPermit {
                j.status = "active"
                try { block(j); j.progress = 1f; j.status = "done"; onDone(true) }
                catch (e: Exception) { j.status = "failed"; j.note = errText(e); onDone(false) }
            }
        }
        return j
    }

    fun clearFinished() { jobs.removeAll { !it.live }; if (jobs.isEmpty()) hidden = true }

    /** Phone → room storage (dest null) or straight to a PC. */
    fun sendLocal(ctx: Context, session: RoomSession, uri: Uri, folder: String, to: String?, onDone: (Boolean) -> Unit = {}) {
        var name = "file"
        // Name is known once the upload starts; the job shows a placeholder until then.
        val dest = to ?: "Room storage"
        val label = runCatching {
            ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (c.moveToFirst() && i >= 0) c.getString(i) else null
            }
        }.getOrNull() ?: name
        name = label
        start(name, "send", dest, { j ->
            Api.uploadUri(ctx, session, uri, folder, to, onProgress = { j.progress = it })
        }, onDone)
    }

    /** PC → room storage (to = null) or PC → another PC (to = its name). */
    fun pcPush(session: RoomSession, from: DeviceRow, path: String, to: String?, onDone: (Boolean) -> Unit = {}) {
        val name = path.substringAfterLast('/')
        start(name, "send", "${from.name} → ${to ?: "Room storage"}", { j ->
            j.progress = -1f
            val r = Api.rpc(session, from.id, "pushToRoom", mapOf("path" to path, "folder" to "/", "to" to to), readTimeoutMs = 900_000)
            if (r.optString("error").isNotBlank()) throw ApiException(r.optString("error"), 400)
        }, onDone)
    }

    /** Room file → another PC (the PC pulls it from the room). */
    fun roomToPc(session: RoomSession, id: String, name: String, device: String, onDone: (Boolean) -> Unit = {}) {
        start(name, "send", "Room storage → $device", { j ->
            j.progress = -1f
            val r = Api.rpc(session, device, "pullFromRoom", mapOf("transferId" to id, "destination" to "/", "fileName" to name), readTimeoutMs = 900_000)
            if (r.optString("error").isNotBlank()) throw ApiException(r.optString("error"), 400)
        }, onDone)
    }

    /** Room file → phone Downloads, with progress. */
    fun downloadRoom(ctx: Context, session: RoomSession, user: User, id: String, name: String) {
        val clean = name.replace('/', '_').replace('\\', '_')
        start(clean, "receive", "This phone", { j ->
            val url = Api.downloadUrl(session, id, user)
            val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val req = DownloadManager.Request(Uri.parse(url)).setTitle(clean)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            if (Build.VERSION.SDK_INT >= 29) req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, clean)
            else req.setDestinationInExternalFilesDir(ctx, Environment.DIRECTORY_DOWNLOADS, clean)
            val dlId = dm.enqueue(req)
            j.progress = -1f
            while (true) {
                delay(400)
                val c = dm.query(DownloadManager.Query().setFilterById(dlId))
                val ok = c.use {
                    if (!it.moveToFirst()) throw java.io.IOException("Download was removed")
                    val st = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    val got = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    val tot = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    if (tot > 0) j.progress = (got.toFloat() / tot).coerceIn(0f, 1f)
                    when (st) {
                        DownloadManager.STATUS_SUCCESSFUL -> true
                        DownloadManager.STATUS_FAILED -> throw java.io.IOException("The download failed")
                        else -> false
                    }
                }
                if (ok) break
            }
        })
    }

    /** PC file → phone Downloads, read in chunks through the room. */
    fun downloadPc(ctx: Context, session: RoomSession, from: DeviceRow, path: String) {
        val name = path.substringAfterLast('/').replace('\\', '_')
        start(name, "receive", from.name, { j ->
            withContext(Dispatchers.IO) {
                val out: java.io.OutputStream
                var finish: () -> Unit = {}
                if (Build.VERSION.SDK_INT >= 29) {
                    val v = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    }
                    val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: throw java.io.IOException("Cannot create the file")
                    out = ctx.contentResolver.openOutputStream(uri)!!
                } else {
                    val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)!!.also { it.mkdirs() }
                    out = java.io.File(dir, name).outputStream()
                }
                out.use { o ->
                    var off = 0L
                    while (true) {
                        val r = Api.rpc(session, from.id, "read", mapOf("path" to path, "offset" to off, "length" to 262_144))
                        if (r.optString("error").isNotBlank()) throw ApiException(r.optString("error"), 400)
                        val bytes = android.util.Base64.decode(r.optString("chunk"), android.util.Base64.DEFAULT)
                        o.write(bytes); off += bytes.size
                        val total = r.optLong("size")
                        if (total > 0) j.progress = (off.toFloat() / total).coerceIn(0f, 1f)
                        if (r.optBoolean("eof") || bytes.isEmpty()) break
                    }
                }
                finish()
            }
        })
    }
}

// ───────────────────────── bottom progress bar ─────────────────────────

@Composable
fun TransfersBar() {
    val jobs = Transfers.jobs
    if (jobs.isEmpty() || Transfers.hidden) return
    val live = jobs.filter { it.live }
    val doneN = jobs.count { it.status == "done" }
    val failedN = jobs.count { it.status == "failed" }
    val overall = if (jobs.isEmpty()) 0f else jobs.map { if (it.status == "done" || it.status == "failed") 1f else it.progress.coerceAtLeast(0f) }.average().toFloat()
    val sending = jobs.any { it.kind == "send" && it.live }
    val title = when {
        live.isNotEmpty() -> "${if (sending) "Sending" else "Receiving"} ${doneN + failedN + 1} of ${jobs.size} · ${(overall * 100).toInt()}%"
        failedN > 0 -> "$doneN done · $failedN failed"
        else -> "All $doneN done"
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (sending) Icons.Filled.Upload else Icons.Filled.Download, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(title, Modifier.weight(1f), fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
                if (live.isEmpty()) TextButton(onClick = { Transfers.clearFinished() }) { Text("Close") }
                IconButton(onClick = { Transfers.minimized = !Transfers.minimized }) {
                    Icon(if (Transfers.minimized) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, if (Transfers.minimized) "Show" else "Minimize")
                }
            }
            if (live.isNotEmpty()) LinearProgressIndicator(progress = { overall }, modifier = Modifier.fillMaxWidth())
            if (!Transfers.minimized) {
                Spacer(Modifier.height(6.dp))
                jobs.takeLast(4).reversed().forEach { JobRow(it) }
            }
        }
    }
}

@Composable
private fun JobRow(j: TransferJob) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(j.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
            Text(
                when (j.status) { "queued" -> "Waiting"; "active" -> if (j.progress >= 0) "${(j.progress * 100).toInt()}%" else "Working…"; "done" -> "Done"; else -> "Failed" },
                style = MaterialTheme.typography.labelMedium,
                color = when (j.status) { "failed" -> MaterialTheme.colorScheme.error; "done" -> MaterialTheme.colorScheme.primary; else -> MaterialTheme.colorScheme.onSurfaceVariant },
            )
        }
        Text(j.dest, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        if (j.status == "active") {
            if (j.progress >= 0) LinearProgressIndicator(progress = { j.progress }, modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
            else LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 2.dp))
        }
        if (j.status == "failed" && j.note.isNotBlank()) Text(j.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
    }
}

// ───────────────────────── Send / Receive page ─────────────────────────

@Composable
fun TransfersPage(session: RoomSession, user: User, onBack: () -> Unit) {
    var view by remember { mutableStateOf(0) } // 0 Sent, 1 Received, 2 Queue
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var inbox by remember { mutableStateOf<List<org.json.JSONObject>>(emptyList()) }
    var err by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    suspend fun loadInbox() {
        loading = true
        try {
            val a = Api.call("inbox", session = session).optJSONArray("inbox") ?: org.json.JSONArray()
            inbox = (0 until a.length()).map { a.getJSONObject(it) }; err = null
        } catch (e: Exception) { err = errText(e) }
        loading = false
    }
    LaunchedEffect(Unit) { loadInbox() }
    val scope = rememberCoroutineScope()
    val sent = Transfers.jobs.filter { it.kind == "send" && !it.live }.reversed()
    val got = Transfers.jobs.filter { it.kind == "receive" && !it.live }.reversed()
    val queue = Transfers.jobs.filter { it.live }.reversed()

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Back") }
            Text("Send / Receive", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            IconButton(onClick = { scope.launch { loadInbox() } }) {
                if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Icon(Icons.Filled.Refresh, "Refresh")
            }
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(view == 0, { view = 0 }, label = { Text("Sent (${sent.size})") })
            FilterChip(view == 1, { view = 1 }, label = { Text("Received (${got.size + inbox.size})") })
            FilterChip(view == 2, { view = 2 }, label = { Text("Queue (${queue.size})") })
        }
        err?.let { Text(it, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        val rows = when (view) { 0 -> sent; 1 -> got; else -> queue }
        LazyColumn(contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (view == 1 && inbox.isNotEmpty()) {
                item { Text("Waiting for this phone", fontWeight = FontWeight.SemiBold) }
                items(inbox) { o ->
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(o.optString("file_name"), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                                Text("From ${o.optString("from_name")}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(onClick = { Transfers.downloadRoom(ctx, session, user, o.optString("id"), o.optString("file_name")) }) { Text("Download") }
                        }
                    }
                }
            }
            if (rows.isEmpty() && !(view == 1 && inbox.isNotEmpty())) item {
                Text(when (view) { 0 -> "Nothing sent yet."; 1 -> "Nothing received yet."; else -> "Nothing in the queue." }, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(rows) { j ->
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) { JobRow(j) }
                }
            }
        }
    }
}

// ───────────────────────── "Send to" chooser ─────────────────────────

/** Pick where to send: room storage and/or one of the PCs in this room. onPick gets null for the room. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SendToDialog(session: RoomSession, title: String, allowRoom: Boolean, excludeId: String?, onDismiss: () -> Unit, onPick: (String?) -> Unit) {
    var pcs by remember { mutableStateOf<List<DeviceRow>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        try { pcs = Api.devicesFrom(Api.devices(session)).filter { it.kind != "web" && it.id != session.deviceId && it.id != excludeId } }
        catch (e: Exception) { err = errText(e); pcs = emptyList() }
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            if (allowRoom) ListItem(
                headlineContent = { Text("Room storage", fontWeight = FontWeight.Medium) },
                supportingContent = { Text("Keep it in the cloud for every device") },
                leadingContent = { Icon(Icons.Filled.Cloud, null, tint = MaterialTheme.colorScheme.primary) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable { onPick(null) },
            )
            when (val l = pcs) {
                null -> Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else -> {
                    if (l.isEmpty()) Text(err ?: "No other PC in this room.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    l.forEach { d ->
                        ListItem(
                            headlineContent = { Text(d.name, fontWeight = FontWeight.Medium) },
                            supportingContent = { Text(if (d.online) "Online" else "Offline · it receives when it comes back") },
                            leadingContent = { Icon(Icons.Filled.Computer, null, tint = if (d.online) Color(0xFF34C759) else MaterialTheme.colorScheme.onSurfaceVariant) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clip(RoundedCornerShape(16.dp)).clickable { onPick(d.name) },
                        )
                    }
                }
            }
        }
    }
}
