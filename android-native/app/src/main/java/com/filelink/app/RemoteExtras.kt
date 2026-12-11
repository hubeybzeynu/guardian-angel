package com.filelink.app

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Remote control extras: pop-up alert on the PC, send a file to the PC, and a File Explorer that slides up with search. */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteAlertSheet(session: RoomSession, target: DeviceRow, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("FileLink") }
    var text by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf("info") }
    var mode by remember { mutableStateOf(AlertMode.OK) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var bad by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Alert or question for ${target.name}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("A box appears in front of everything on the screen someone is looking at. Questions wait for the answer.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(mode == AlertMode.OK, { mode = AlertMode.OK }, label = { Text("Alert") })
                FilterChip(mode == AlertMode.YESNO, { mode = AlertMode.YESNO }, label = { Text("Yes / No") })
                FilterChip(mode == AlertMode.TEXT, { mode = AlertMode.TEXT }, label = { Text("Typed answer") })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("info" to "Info", "warning" to "Warning", "error" to "Error").forEach { (k, l) ->
                    FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(l) })
                }
            }
            OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Title") })
            OutlinedTextField(text, { if (it.length <= 500) text = it }, Modifier.fillMaxWidth(), minLines = 3, maxLines = 6, label = { Text(if (mode == AlertMode.OK) "Message" else "Question") })
            result?.let { Text(it, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium) }
            Button(
                enabled = !busy && text.isNotBlank(), modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(25.dp),
                onClick = {
                    busy = true; result = if (mode == AlertMode.OK) null else "Waiting for the answer on ${target.name}…"; bad = false
                    scope.launch {
                        try {
                            val ans = Api.showOnPc(session, target.id, title.ifBlank { "FileLink" }, text.trim(), kind, mode)
                            result = when (mode) { AlertMode.OK -> "Shown on ${target.name}"; AlertMode.YESNO -> "${target.name} answered: $ans"; AlertMode.TEXT -> if (ans.isBlank()) "${target.name} closed it without typing" else "${target.name} answered: $ans" }
                            if (mode == AlertMode.OK) text = ""
                        } catch (e: Exception) { result = errText(e); bad = true }
                        busy = false
                    }
                },
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = androidx.compose.ui.graphics.Color.White)
                else { Icon(Icons.Filled.NotificationsActive, null); Spacer(Modifier.width(8.dp)); Text(if (mode == AlertMode.OK) "Send alert" else "Ask") }
            }
        }
    }
}

/** Pick files on the phone and send them to the PC (saved in its "FileLink Received" folder). */
@Composable
fun RemoteSendFile(session: RoomSession, target: DeviceRow, onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var sending by remember { mutableStateOf(false) }
    var line by remember { mutableStateOf("") }
    var pct by remember { mutableStateOf(0f) }
    var done by remember { mutableStateOf<List<String>>(emptyList()) }
    var failed by remember { mutableStateOf<String?>(null) }
    if (!sending) {
        FileLinkPicker(onDismiss = onClose, onPicked = { uris: List<Uri> ->
            sending = true
            scope.launch {
                val ok = mutableListOf<String>()
                uris.forEachIndexed { i, u ->
                    line = "Sending ${i + 1} of ${uris.size}…"; pct = 0f
                    try { ok.add(Api.pushFileToPc(ctx, session, target, u) { got, total -> if (total > 0) pct = got.toFloat() / total }) }
                    catch (e: Exception) { failed = errText(e); return@forEachIndexed }
                }
                done = ok; line = ""
            }
        })
    } else AlertDialog(
        onDismissRequest = { if (line.isEmpty()) onClose() },
        title = { Text(if (line.isNotEmpty()) "Sending to ${target.name}" else if (failed != null) "Could not finish" else "Sent to ${target.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (line.isNotEmpty()) { Text(line); LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth()); Text("${(pct * 100).toInt()}%", style = MaterialTheme.typography.bodySmall) }
                done.forEach { Text("Saved: $it", style = MaterialTheme.typography.bodySmall) }
                failed?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { if (line.isEmpty()) TextButton(onClick = onClose) { Text("Done") } },
    )
}

/** File Explorer for the PC. It slides up from the bottom (a bottom sheet) and has a search box that also looks inside subfolders. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteExplorerSheet(session: RoomSession, target: DeviceRow, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var path by remember { mutableStateOf("/") }
    var folders by remember { mutableStateOf<List<FolderRow>>(emptyList()) }
    var files by remember { mutableStateOf<List<FileRow>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<Pair<String, Boolean>>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val q = query.trim().lowercase()

    LaunchedEffect(path) {
        loading = true; error = null
        try { val (fo, fi) = Api.filesFrom(Api.rpc(session, target.id, "list", mapOf("path" to path))); folders = fo; files = fi }
        catch (e: Exception) { error = errText(e); folders = emptyList(); files = emptyList() }
        loading = false
    }
    // The PC walks the subfolders for us; wait until typing pauses.
    LaunchedEffect(q, path) {
        hits = emptyList()
        if (q.length < 2) { searching = false; return@LaunchedEffect }
        delay(450); searching = true
        try {
            val r = Api.rpc(session, target.id, "search", mapOf("path" to path, "query" to q), readTimeoutMs = 60_000)
            val a = r.optJSONArray("matches")
            hits = (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it).let { o -> o.optString("path") to o.optBoolean("dir") } }
        } catch (e: Exception) { error = errText(e) }
        searching = false
    }
    fun openOnPc(p: String) {
        scope.launch {
            note = try { Api.exec(session, target.id, "start \"\" \"${p.replace("\"", "")}\"") { }; "Opening on ${target.name}…" } catch (e: Exception) { errText(e) }
            delay(2500); note = null
        }
    }
    fun up() { path = path.trimEnd('/', '\\').let { p -> val i = maxOf(p.lastIndexOf('/'), p.lastIndexOf('\\')); if (i <= 0) "/" else p.substring(0, i) } }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).imePadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (path != "/") IconButton(onClick = { query = ""; up() }) { Icon(Icons.Filled.ArrowBack, "Up one folder") }
                Column(Modifier.weight(1f).padding(start = if (path == "/") 4.dp else 0.dp)) {
                    Text("Files on ${target.name}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(if (path == "/") "Shared folder" else path, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (loading || searching) ClaudeSpinner(Modifier.size(20.dp), strokeWidth = 2.dp)
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close") }
            }
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), singleLine = true, shape = RoundedCornerShape(28.dp),
                placeholder = { Text("Search this folder and its subfolders") },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "Clear") } },
            )
            note?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
            error?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            LazyColumn(Modifier.weight(1f)) {
                if (q.length >= 2) {
                    if (hits.isEmpty() && !searching) item { Text("Nothing found for \"$query\".", Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    items(hits) { (p, dir) ->
                        ExplorerRow(if (dir) Icons.Filled.Folder else Icons.Filled.InsertDriveFile, p.substringAfterLast('/').substringAfterLast('\\'), p, null) {
                            if (dir) { query = ""; path = p } else openOnPc(p)
                        }
                    }
                } else {
                    items(folders) { f -> ExplorerRow(Icons.Filled.Folder, f.name, null, null) { path = f.path } }
                    items(files) { f -> ExplorerRow(Icons.Filled.InsertDriveFile, f.name, null, fmtSize(f.size)) { openOnPc(f.id) } }
                    if (!loading && folders.isEmpty() && files.isEmpty() && error == null) item { Text("This folder is empty.", Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
}

@Composable
private fun ExplorerRow(icon: androidx.compose.ui.graphics.vector.ImageVector, name: String, sub: String?, size: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        size?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
