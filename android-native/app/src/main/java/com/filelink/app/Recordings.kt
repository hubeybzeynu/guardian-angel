package com.filelink.app

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/** 1:02:03, or 2 d 1:02:03 for very long recordings. */
internal fun clock(total: Long): String {
    val s = total.coerceAtLeast(0)
    val d = s / 86400
    return (if (d > 0) "$d d " else "") + "%d:%02d:%02d".format((s / 3600) % 24, (s / 60) % 60, s % 60)
}

private fun kindOf(name: String): String = when (name.substringAfterLast('.').lowercase()) {
    "wav", "mp3", "m4a", "aac", "ogg" -> "sound"
    "mp4", "mov", "mkv", "webm" -> "video"
    "jpg", "jpeg", "png", "webp", "gif" -> "picture"
    else -> "file"
}

private fun sizeText(b: Long) = when {
    b >= 1L shl 30 -> "%.1f GB".format(b / 1073741824.0)
    b >= 1L shl 20 -> "%.1f MB".format(b / 1048576.0)
    else -> "${b / 1024} KB"
}

private fun mimeOf(name: String) = when (name.substringAfterLast('.').lowercase()) {
    "wav" -> "audio/x-wav"; "mp3" -> "audio/mpeg"; "m4a", "aac" -> "audio/mp4"; "ogg" -> "audio/ogg"
    "mp4", "mov" -> "video/mp4"; "webm" -> "video/webm"; "mkv" -> "video/x-matroska"
    "png" -> "image/png"; "webp" -> "image/webp"; "gif" -> "image/gif"; else -> "image/jpeg"
}

/** Android 9 and older ask before an app may write to the shared storage. */
internal fun mayStore(ctx: Context) =
    Build.VERSION.SDK_INT >= 29 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

/** Saves sound to Music/FileLink, videos to Movies/FileLink and pictures to Pictures/FileLink, where the phone's own apps find them. */
internal fun storeOnPhone(ctx: Context, name: String, write: (OutputStream) -> Long): String {
    val mime = mimeOf(name)
    val (base, dir) = when (kindOf(name)) {
        "sound" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MUSIC
        "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MOVIES
        else -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_PICTURES
    }
    if (Build.VERSION.SDK_INT >= 29) {
        val v = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$dir/FileLink"); put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = ctx.contentResolver.insert(base, v) ?: throw ApiException("The phone's storage did not accept the file", 500)
        try {
            val n = ctx.contentResolver.openOutputStream(uri)!!.use(write)
            ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            Api.store?.addDownload(name, n, uri.toString(), mime)
        } catch (e: Throwable) { ctx.contentResolver.delete(uri, null, null); throw e }
    } else {
        @Suppress("DEPRECATION") val folder = File(Environment.getExternalStoragePublicDirectory(dir), "FileLink").also { it.mkdirs() }
        val f = File(folder, name)
        try {
            val n = f.outputStream().use(write)
            MediaScannerConnection.scanFile(ctx, arrayOf(f.absolutePath), arrayOf(mime), null)
            Api.store?.addDownload(name, n, Uri.fromFile(f).toString(), mime)
        } catch (e: Throwable) { f.delete(); throw e }
    }
    return "$dir/FileLink"
}

private suspend fun saveFromUrl(ctx: Context, url: String, name: String, size: Long, onPart: (Float) -> Unit): String = withContext(Dispatchers.IO) {
    val c = URL(url).openConnection() as HttpURLConnection
    c.connectTimeout = 20_000; c.readTimeout = 60_000
    try {
        if (c.responseCode !in 200..299) throw ApiException("Download failed (${c.responseCode})", c.responseCode)
        val total = c.contentLengthLong.takeIf { it > 0 } ?: size
        storeOnPhone(ctx, name) { out ->
            val buf = ByteArray(64 * 1024); var done = 0L
            c.inputStream.use { inp ->
                while (true) {
                    ensureActive()
                    val n = inp.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n
                    if (total > 0) onPart((done.toFloat() / total).coerceIn(0f, 1f))
                }
            }
            done
        }
    } finally { c.disconnect() }
}

/** Everything recorded or captured on one PC, newest first. It comes from the room's storage, so the PC may be off. */
internal suspend fun captures(session: RoomSession, pc: String, folders: List<String> = listOf("/Recordings", "/Screenshots", "/Camera")): List<FileRow> = coroutineScope {
    folders.map { p -> async { runCatching { Api.filesFrom(Api.ls(session, p, null)).second }.getOrDefault(emptyList()) } }.awaitAll().flatten()
        .filter { it.from == pc || it.name.startsWith("$pc ") }.sortedByDescending { it.created }
}

private fun oops(e: Throwable) = if (e is ApiException) e.message ?: "That did not work" else "No connection."

/** Saved sounds, videos and pictures: play, save on the phone, delete. */
@Composable
internal fun CaptureList(session: RoomSession, files: List<FileRow>, onNote: (String) -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf<String?>(null) }
    var url by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var part by remember { mutableStateOf(0f) }
    var sure by remember { mutableStateOf<FileRow?>(null) }
    var waiting by remember { mutableStateOf<FileRow?>(null) }

    fun save(f: FileRow) {
        scope.launch {
            busy = f.id; part = 0f
            try { onNote("Saved in " + saveFromUrl(ctx, Api.downloadUrl(session, f.id, null), f.name, f.size) { part = it }) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { onNote(oops(e)) }
            busy = null
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val f = waiting; waiting = null
        if (ok && f != null) save(f) else onNote("Allow storage in the phone's app settings to save recordings.")
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        files.forEach { f ->
            val kind = kindOf(f.name); val on = open == f.id
            Surface(shape = RoundedCornerShape(18.dp), color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().animateContentSize()) {
                Column(Modifier.padding(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FilledIconButton(onClick = {
                            if (on) { open = null; url = null } else scope.launch {
                                busy = f.id; part = 0f
                                try { url = Api.downloadUrl(session, f.id, null); open = f.id } catch (e: Exception) { onNote(oops(e)) }
                                busy = null
                            }
                        }) { Icon(if (on) Icons.Filled.Close else if (kind == "picture") Icons.Filled.Image else Icons.Filled.PlayArrow, if (on) "Close" else "Play") }
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(f.name.substringBeforeLast('.'), maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
                            Text((if (" sound " in f.name) clock(f.size / 16000) + ", " else "") + sizeText(f.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(enabled = busy == null, onClick = { if (mayStore(ctx)) save(f) else { waiting = f; ask.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE) } }) { Icon(Icons.Filled.Download, "Save on this phone") }
                        IconButton(onClick = { sure = f }) { Icon(Icons.Filled.Delete, "Delete", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    if (busy == f.id) { if (part > 0f) LinearProgressIndicator({ part }, Modifier.fillMaxWidth().padding(8.dp)) else LinearProgressIndicator(Modifier.fillMaxWidth().padding(8.dp)) }
                    val u = url
                    if (on && u != null) when (kind) {
                        "sound" -> SoundPlayer(u, onNote)
                        "video" -> AndroidView({ c -> VideoView(c).apply { setMediaController(MediaController(c).also { it.setAnchorView(this) }); setVideoURI(Uri.parse(u)); setOnErrorListener { _, _, _ -> onNote("This video could not be played here. Save it and open it with your gallery."); true }; setOnPreparedListener { start() } } },
                            Modifier.fillMaxWidth().padding(top = 8.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)), onRelease = { it.stopPlayback() })
                        else -> NetPicture(u)
                    }
                }
            }
        }
    }
    sure?.let { f ->
        AlertDialog(onDismissRequest = { sure = null }, title = { Text("Delete this recording?") }, text = { Text("${f.name} is removed from the room for everyone.") },
            confirmButton = { TextButton(onClick = {
                sure = null
                scope.launch { try { Api.call("rm", mapOf("items" to listOf(mapOf("kind" to "file", "name" to f.name, "id" to f.id))), session = session); if (open == f.id) open = null; onChanged() } catch (e: Exception) { onNote(oops(e)) } }
            }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { sure = null }) { Text("Cancel") } })
    }
}

@Composable
private fun NetPicture(url: String) {
    val bmp by produceState<android.graphics.Bitmap?>(null, url) { value = withContext(Dispatchers.IO) { runCatching { URL(url).openStream().use { android.graphics.BitmapFactory.decodeStream(it) } }.getOrNull() } }
    bmp?.let { androidx.compose.foundation.Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)), contentScale = androidx.compose.ui.layout.ContentScale.FillWidth) } ?: LoadingRow()
}

@Composable
private fun SoundPlayer(url: String, onNote: (String) -> Unit) {
    val mp = remember(url) { MediaPlayer() }
    var ready by remember(url) { mutableStateOf(false) }
    var playing by remember(url) { mutableStateOf(false) }
    var pos by remember(url) { mutableStateOf(0) }
    var drag by remember(url) { mutableStateOf<Float?>(null) }
    DisposableEffect(url) {
        mp.setOnPreparedListener { ready = true; it.start(); playing = true }
        mp.setOnCompletionListener { playing = false }
        mp.setOnErrorListener { _, _, _ -> onNote("This recording could not be played here. Save it and open it with your music app."); playing = false; true }
        runCatching { mp.setDataSource(url); mp.prepareAsync() }.onFailure { onNote("This recording could not be opened.") }
        onDispose { mp.release() }
    }
    LaunchedEffect(playing) { while (playing) { pos = runCatching { mp.currentPosition }.getOrDefault(pos); delay(300) } }
    val length = if (ready) runCatching { mp.duration }.getOrDefault(0).coerceAtLeast(1) else 1
    Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(enabled = ready, onClick = { if (playing) mp.pause() else mp.start(); playing = !playing }) { Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play") }
        Slider(drag ?: (pos.toFloat() / length).coerceIn(0f, 1f), { drag = it }, Modifier.weight(1f), enabled = ready, onValueChangeFinished = { drag?.let { d -> pos = (d * length).toInt(); mp.seekTo(pos) }; drag = null })
        Spacer(Modifier.width(8.dp))
        Text(if (ready) "${clock(pos / 1000L)} / ${clock(length / 1000L)}" else "Loading", style = MaterialTheme.typography.labelSmall)
    }
}

/** Records the PC's microphone, or its screen with the voice, for as long as you like. The PC records: the app and the phone may be closed. */
@Composable
internal fun RecorderCard(session: RoomSession, target: DeviceRow, kind: String) {
    val scope = rememberCoroutineScope()
    var state by remember(target.id, kind) { mutableStateOf<JSONObject?>(null) }
    var files by remember(target.id, kind) { mutableStateOf<List<FileRow>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var voice by remember { mutableStateOf(true) }
    var note by remember(target.id) { mutableStateOf<String?>(null) }
    var seconds by remember(target.id, kind) { mutableStateOf(0L) }
    var round by remember { mutableStateOf(0) }
    val recording = state?.optBoolean("recording") == true

    fun take(s: JSONObject) { state = s; seconds = s.optLong("seconds") }
    LaunchedEffect(target.id, kind) {
        while (true) {
            runCatching { Api.rpc(session, target.id, "recorder", mapOf("op" to "status", "kind" to kind)) }.onSuccess { s ->
                val before = state?.optJSONArray("saved")?.toString(); take(s)
                if (before != s.optJSONArray("saved")?.toString()) round++
            }
            delay(15_000)
        }
    }
    LaunchedEffect(recording) { while (recording) { delay(1000); seconds++ } }
    LaunchedEffect(target.id, kind, round) { files = captures(session, target.name, listOf("/Recordings")).filter { (kindOf(it.name) == "video") == (kind == "screen") } }

    Card(shape = RoundedCornerShape(20.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (kind == "screen") "Record the screen" else "Record the sound", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                val beat by rememberInfiniteTransition(label = "rec").animateFloat(1f, if (recording) 1.35f else 1f, infiniteRepeatable(tween(1200), RepeatMode.Restart), label = "ring")
                Box(contentAlignment = Alignment.Center) {
                    if (recording) Box(Modifier.size(56.dp).scale(beat).clip(CircleShape).background(MaterialTheme.colorScheme.error.copy(alpha = (1.35f - beat).coerceIn(0f, 0.35f))))
                    FilledIconButton(
                        enabled = !busy, modifier = Modifier.size(56.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = if (recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.surfaceContainerHighest, contentColor = if (recording) Color.White else MaterialTheme.colorScheme.error),
                        onClick = {
                            scope.launch {
                                busy = true; note = null
                                try {
                                    take(Api.rpc(session, target.id, "recorder", mapOf("op" to if (recording) "stop" else "start", "kind" to kind, "voice" to voice)))
                                    round++
                                } catch (e: Exception) { note = oops(e).let { if (it.contains("nsupported") || it.contains("Unknown request")) "${target.name} needs the newest FileLink agent to record." else it } }
                                busy = false
                                delay(15_000); round++ // a long last part may still be on its way to the room
                            }
                        },
                    ) { if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) else Icon(if (recording) Icons.Filled.Stop else Icons.Filled.FiberManualRecord, if (recording) "Stop recording" else "Start recording", Modifier.size(28.dp)) }
                }
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(clock(seconds), fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (busy && recording) "Saving the recording" else if (recording) "Recording. You can close the app, it goes on." else "Records on the PC until you stop, even for days.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (kind == "screen") Row(verticalAlignment = Alignment.CenterVertically) { Text("Record voice", Modifier.weight(1f)); Switch(if (recording) state?.optBoolean("voice") ?: voice else voice, { voice = it }, enabled = !recording) }
            (note ?: state?.optString("error")?.ifBlank { null })?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium) }
            AnimatedVisibility(files.isNotEmpty()) { CaptureList(session, files, { note = it }) { round++ } }
        }
    }
}

/** What one PC has in the room's storage. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeviceStorageSheet(session: RoomSession, pc: String, onClose: () -> Unit) {
    var files by remember { mutableStateOf<List<FileRow>?>(null) }
    var tab by remember { mutableStateOf("all") }
    var note by remember { mutableStateOf<String?>(null) }
    var round by remember { mutableStateOf(0) }
    LaunchedEffect(pc, round) { files = captures(session, pc) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(true)) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 32.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(pc, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            val all = files
            if (all == null) LoadingRow()
            else if (all.isEmpty()) Text("Nothing saved yet. Record this PC in Control Center, under Audio or Display.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            else {
                Text(sizeText(all.sumOf { it.size }) + " in the room", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.horizontalScrollCompat(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("all" to "All", "sound" to "Sound", "video" to "Screen", "picture" to "Pictures").forEach { (k, l) ->
                        FilterChip(tab == k, { tab = k }, label = { Text("$l ${all.count { k == "all" || kindOf(it.name) == k }}") })
                    }
                }
                note?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                CaptureList(session, all.filter { tab == "all" || kindOf(it.name) == tab }, { note = it }) { round++ }
            }
        }
    }
}
